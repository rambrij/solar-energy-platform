import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume, openWorkspaceLink } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const reason = 'Optional guest buyer snapshot acceptance';

test('POS-004 captures optional guest details once and protects the receipt snapshot', async ({ page, browser }) => {
  test.setTimeout(120_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const suffix = randomUUID().slice(0, 8);
  const product = await createStockedProduct(page, admin, 'E2E-BUYER-' + suffix, 10, reason);
  const employees = await apiAs(page, admin, '/api/v1/vendor/employees');
  expect(employees.status).toBe(200);
  const registerId = employees.body.find((row: { username: string }) =>
    row.username === demo.vendorAdmin.username)?.registerIds[0];
  expect(registerId).toBeTruthy();
  const session = await openOrResume(page, admin, registerId);
  const buyer = {
    name: 'Walk-in Buyer ' + suffix,
    contact: 'buyer-' + suffix + '@example.test',
    taxId: 'TAX-' + suffix,
    address: '10 Test Lane\nSolar City',
  };

  const unpaidDrafts = new Set<string>();
  const receipt = page.getByRole('region', { name: 'Sale receipt' });
  const snapshot = receipt.getByRole('region', { name: 'Buyer details at sale' });
  const include = page.getByLabel('Include buyer details supplied for this sale');
  async function addProduct() {
    const scanner = page.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
    await scanner.fill(product.sku);
    await scanner.press('Enter');
    await expect(page.getByText('Added ' + product.name, { exact: true })).toBeVisible();
    await openWorkspaceLink(page, 'Current Bill');
  }
  async function reserve() {
    const saved = page.waitForResponse(response => response.url().endsWith(pos + '/drafts') &&
      response.request().method() === 'POST');
    await page.getByRole('button', { name: 'Reserve walk-in sale without payment' }).click();
    const response = await saved;
    expect(response.status(), await response.text()).toBe(200);
    const id: string = (await response.json()).id;
    unpaidDrafts.add(id);
    await expect(include).not.toBeChecked();
    expect(await page.evaluate(key => sessionStorage.getItem(key), 'pos-reserved-attempt-v1:' + session)).toBeNull();
    return id;
  }

  try {
    await page.goto('/vendor/pos');
    await page.getByRole('button', { name: 'Resume register ' + registerId, exact: true }).click();
    await addProduct();
    await expect(include).not.toBeChecked();
    await include.check();
    await page.getByLabel('Buyer name', { exact: true }).fill('  ' + buyer.name + '  ');
    await page.getByLabel('Buyer contact (optional)', { exact: true }).fill(buyer.contact);
    await page.getByLabel('Buyer tax identifier (optional)', { exact: true }).fill(buyer.taxId);
    await page.getByLabel('Buyer address', { exact: true }).fill(buyer.address);
    const orderId = await reserve();
    const receiptPath = pos + '/receipts/' + orderId;
    expect((await apiAs(page, admin, receiptPath)).status).toBe(404);
    const unpaid = await apiAs(page, admin, pos + '/drafts/' + orderId);
    expect(unpaid.status).toBe(200);
    expect(JSON.stringify(unpaid.body)).not.toContain(buyer.contact);

    const draft = page.getByRole('region', { name: 'Draft ' + orderId });
    await draft.getByLabel('Cash received for reserved sale').fill('10');
    const paid = page.waitForResponse(response => response.url().endsWith(pos + '/drafts/' + orderId + '/finalize-cash'));
    await draft.getByRole('button', { name: 'Complete reserved cash sale' }).click();
    const paidResponse = await paid;
    expect(paidResponse.status(), await paidResponse.text()).toBe(200);
    unpaidDrafts.delete(orderId);
    const original = await paidResponse.json();
    expect(original.customer_id).toBeNull();
    expect(original.buyer).toEqual(buyer);
    await expect(snapshot.getByText(buyer.name, { exact: true })).toBeVisible();
    await expect(snapshot.getByText(buyer.contact, { exact: true })).toBeVisible();

    await page.goto('/vendor/pos/sales-history');
    await page.getByLabel('Order reference or receipt').fill(orderId);
    await page.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
    await page.getByRole('button', { name: 'Open receipt ' + original.receipt_number, exact: true }).click();
    await expect(snapshot.getByText(buyer.taxId, { exact: true })).toBeVisible();
    await expect(snapshot.getByText(/10 Test Lane\s+Solar City/)).toBeVisible();
    const copy = await apiAs(page, admin, receiptPath + '/reprint', 'POST', { reason: 'Requested copy' });
    expect(copy.status, JSON.stringify(copy.body)).toBe(200);
    expect(copy.body).toMatchObject({ id: orderId, receipt_number: original.receipt_number, copy: true, buyer });

    for (const { actor, path, status } of [
      { actor: demo.cashier, path: receiptPath, status: 403 },
      { actor: demo.vendorBAdmin, path: receiptPath, status: 404 },
      { actor: demo.customer, path: '/api/v1/customer/orders/' + orderId + '/receipt', status: 404 },
    ]) {
      const context = await browser.newContext();
      try {
        const viewer = await context.newPage();
        const token = await signIn(viewer, actor.username, actor.password);
        const denied = await apiAs(viewer, token, path);
        expect(denied.status).toBe(status);
        for (const value of Object.values(buyer)) expect(JSON.stringify(denied.body)).not.toContain(value);
      } finally {
        await context.close();
      }
    }

    await page.goto('/vendor/pos');
    await addProduct();
    await include.check();
    await page.getByLabel('Buyer contact (optional)').fill('discard-' + buyer.contact);
    const laterDraft = await reserve();
    const later = page.getByRole('region', { name: 'Draft ' + laterDraft });
    await later.getByLabel('Cancellation reason').fill(reason);
    const cancelled = page.waitForResponse(response => response.url().endsWith(pos + '/drafts/' + laterDraft + '/cancel'));
    await later.getByRole('button', { name: 'Cancel draft ' + laterDraft }).click();
    expect((await cancelled).status()).toBe(200);
    unpaidDrafts.delete(laterDraft);
    await expect(include).not.toBeChecked();
    await page.getByLabel('Cash received', { exact: true }).fill('10');
    const guestSale = page.waitForResponse(response => response.url().endsWith(pos + '/sales') &&
      response.request().method() === 'POST');
    await page.getByRole('button', { name: 'Complete cash sale' }).click();
    const guestResponse = await guestSale;
    expect(guestResponse.status(), await guestResponse.text()).toBe(200);
    const guest = await guestResponse.json();
    expect(guest.customer_id).toBeNull();
    expect(guest).not.toHaveProperty('buyer');
    await expect(receipt.getByText(guest.id, { exact: true })).toBeVisible();
    await expect(snapshot).toHaveCount(0);
  } finally {
    for (const id of unpaidDrafts) {
      const cancelled = await apiAs(page, admin, pos + '/drafts/' + id + '/cancel', 'POST', { reason });
      expect.soft(cancelled.status, JSON.stringify(cancelled.body)).toBe(200);
    }
  }
});
