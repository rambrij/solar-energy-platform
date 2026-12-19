import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume, openWorkspaceLink } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';

test('POS-011, POS-026 and POS-027 recover and reprint the original receipt and tax invoice', async ({ page }) => {
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const employees = await apiAs(page, admin, '/api/v1/vendor/employees');
  expect(employees.status).toBe(200);
  const actor = employees.body.find((row: { username: string }) => row.username === demo.vendorAdmin.username);
  const registerId: number = actor.registerIds[0];
  await openOrResume(page, admin, registerId);
  const product = await createStockedProduct(page, admin, 'POS011-' + randomUUID().slice(0, 8), 12, 'POS connectivity acceptance');

  await page.goto('/vendor/pos');
  await page.getByRole('button', { name: 'Resume register ' + registerId, exact: true }).click();
  const scanner = page.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
  await page.route('**/api/v1/vendor/pos/catalogue/scan?*', route => route.abort('internetdisconnected'), { times: 1 });
  await scanner.fill(product.sku);
  await scanner.press('Enter');
  await expect(page.getByText('Scan lookup was not confirmed. Retry the scan; no item was added.')).toBeVisible();
  await openWorkspaceLink(page, 'Current Bill');
  await expect(page.getByRole('button', { name: 'Complete cash sale' })).toBeDisabled();
  await expect(page.getByRole('region', { name: 'Sale receipt' })).toHaveCount(0);

  await page.goto('/vendor/pos');
  await scanner.fill(product.sku);
  await scanner.press('Enter');
  await expect(page.getByText('Added ' + product.name, { exact: true })).toBeVisible();
  await openWorkspaceLink(page, 'Current Bill');
  await page.getByLabel('Request tax invoice').check();
  await page.getByLabel('Cash received', { exact: true }).fill('12');

  const sent: { key: string | undefined; body: unknown }[] = [];
  let committed: { id: string; receipt_number: number } | undefined;
  await page.route('**/api/v1/vendor/pos/sales', async route => {
    const request = route.request();
    sent.push({ key: request.headers()['idempotency-key'], body: request.postDataJSON() });
    if (sent.length === 1) {
      const response = await route.fetch();
      expect(response.status(), await response.text()).toBe(200);
      committed = await response.json();
      await route.abort('connectionreset');
    } else if (sent.length === 2) {
      await route.fulfill({ status: 409, json: { detail: 'Unable to confirm the original request' } });
    } else if (sent.length === 3) {
      await route.fulfill({ status: 200, json: {} });
    } else {
      await route.continue();
    }
  });

  await page.getByRole('button', { name: 'Complete cash sale' }).click();
  const uncertain = page.getByRole('alert').filter({ hasText: 'Sale outcome is unconfirmed' });
  const receipt = page.getByRole('region', { name: 'Sale receipt' });
  await expect(uncertain).toContainText('Do not collect cash again.');
  await expect(receipt).toHaveCount(0);
  expect(committed?.id).toBeTruthy();
  expect(sent[0].key).toBeTruthy();
  const savedReceipt = await apiAs(page, admin, pos + '/receipts/' + committed!.id);
  expect(savedReceipt.status).toBe(200);

  await page.reload();
  await expect(page.getByText(/A saved sale is awaiting confirmation/)).toBeVisible();
  const retry = page.getByRole('button', { name: 'Retry same sale' });
  for (const count of [2, 3]) {
    await retry.click();
    await expect.poll(() => sent.length).toBe(count);
    await expect(uncertain).toBeVisible();
    await expect(receipt).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Complete cash sale' })).toHaveCount(0);
  }

  await retry.click();
  await expect(receipt.getByRole('heading', { name: 'Receipt ' + savedReceipt.body.branch_id + '/' + committed!.receipt_number })).toBeVisible();
  expect(sent).toEqual([sent[0], sent[0], sent[0], sent[0]]);
  const recoveredReceipt = await apiAs(page, admin, pos + '/receipts/' + committed!.id);
  expect(recoveredReceipt.body).toEqual(savedReceipt.body);
  const stock = await apiAs(page, admin, pos + '/catalogue/scan?code=' + encodeURIComponent(product.sku));
  expect(stock.status).toBe(200);
  expect(stock.body).toMatchObject({ id: product.id, quantity: 3 });
  await openWorkspaceLink(page, 'Current Bill');
  await expect(retry).toHaveCount(0);

  await page.goto('/vendor/pos/sales-history');
  await page.getByLabel('Order reference or receipt').fill(String(committed!.receipt_number));
  await page.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
  const openReceipt = page.getByRole('button', { name: 'Open receipt ' + committed!.receipt_number, exact: true });
  const receiptPath = pos + '/receipts/' + committed!.id;
  await page.route('**' + receiptPath, route => route.fulfill({
    status: 200, json: { ...savedReceipt.body, receipt_number: committed!.receipt_number + 1 },
  }), { times: 1 });
  await openReceipt.click();
  await expect(page.getByRole('alert')).toContainText('did not match this paid sale');
  await expect(receipt).toHaveCount(0);
  await openReceipt.click();
  await expect(receipt.getByRole('heading', { name: 'Receipt ' + savedReceipt.body.branch_id + '/' + committed!.receipt_number })).toBeVisible();
  await expect(receipt.getByText(committed!.id, { exact: true })).toBeVisible();
  await expect(receipt.getByRole('region', { name: 'Confirmed sale tenders' })).toContainText('CASH');
  const invoice = savedReceipt.body.invoices[0];
  expect(invoice.invoice_number).toBeTruthy();
  expect(invoice.issued_at).toBeTruthy();
  const printCopy = receipt.getByRole('button', { name: 'Reprint copy', exact: true });
  const reprint = page.waitForResponse(response =>
    response.url().endsWith(receiptPath + '/reprint') && response.request().method() === 'POST');
  await receipt.getByLabel("Receipt copy reason").fill("Requested copy");
  await printCopy.click();
  const copied = await reprint;
  expect(copied.status(), await copied.text()).toBe(200);
  expect(await copied.json()).toEqual({ ...savedReceipt.body, copy: true });
  await expect(receipt.getByRole('heading', { name: 'COPY · Receipt ' + savedReceipt.body.branch_id + '/' + committed!.receipt_number })).toBeVisible();
  const invoiceCopy = receipt.getByRole('region', { name: 'Linked tax invoices' });
  await expect(invoiceCopy.getByText('COPY · Tax invoice ' + invoice.invoice_number, { exact: false })).toBeVisible();
  await expect(invoiceCopy.locator('time')).toHaveAttribute('datetime', new Date(invoice.issued_at).toISOString());
  expect((await apiAs(page, admin, receiptPath)).body).toEqual(savedReceipt.body);
  expect(sent).toHaveLength(4);
});
