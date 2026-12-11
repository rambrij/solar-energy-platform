import { randomUUID } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';

const pos = '/api/v1/vendor/pos';
const fixtureReason = 'POS exchange browser acceptance';

type Employee = { username: string; roleIds: number[]; registerIds: number[] };
type Product = { id: number; sku: string; name: string };
type Receipt = {
  id: string;
  branch_id: number;
  receipt_number: number;
  exchange_return_id: string;
  exchange_difference: number;
  payment_mode: string;
  cash_received: number;
};

async function openOrResume(page: Page, token: string, registerId: number): Promise<string> {
  const active = await apiAs(page, token, pos + '/sessions/active');
  expect(active.status).toBe(200);
  const session = active.body.find((row: { registerId: number; state: string }) =>
    row.registerId === registerId && row.state === 'OPEN');
  if (session) return session.id;

  const opened = await apiAs(page, token, pos + '/sessions', 'POST', { registerId, openingFloat: 0 });
  expect(opened.status, JSON.stringify(opened.body)).toBe(200);
  return opened.body.id;
}

async function createStockedProduct(page: Page, token: string, suffix: string, price: number): Promise<Product> {
  const created = await apiAs(page, token, '/api/v1/vendor/products', 'POST', {
    sku: 'E2E-EXCHANGE-' + suffix,
    name: 'Exchange fixture ' + suffix,
    price, taxRate: 0, published: true, expectedVersion: 0, reason: fixtureReason,
  });
  expect(created.status, JSON.stringify(created.body)).toBe(200);
  const product = created.body as Product;
  expect(product.id).toBeGreaterThan(0);
  const receipt = await apiAs(page, token, '/api/v1/vendor/inventory/receipts', 'POST', {
    productId: product.id, quantity: 4, reason: fixtureReason,
  }, randomUUID());
  expect(receipt.status, JSON.stringify(receipt.body)).toBe(200);
  return product;
}

test('POS exchange simulates both price directions and recovers the original receipts', async ({ page, browser }) => {
  test.setTimeout(120_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const employeePath = '/api/v1/vendor/employees';
  const employees = await apiAs(page, admin, employeePath);
  expect(employees.status).toBe(200);
  const maker = (employees.body as Employee[]).find(row => row.username === demo.cashier.username)!;
  const reviewer = (employees.body as Employee[]).find(row => row.username === demo.vendorAdmin.username)!;
  expect(maker.registerIds).toHaveLength(1);
  expect(reviewer.registerIds).toHaveLength(1);

  const makerRolesPath = employeePath + '/' + encodeURIComponent(maker.username) + '/roles';
  const reviewerRegistersPath = employeePath + '/' + encodeURIComponent(reviewer.username) + '/registers';
  const roles = await apiAs(page, admin, '/api/v1/vendor/roles');
  expect(roles.status).toBe(200);
  const roleKey = 'e2e-exchange-intake';
  let role = (roles.body as { key: string; id: number }[]).find(row => row.key === roleKey);
  if (!role) {
    const created = await apiAs(page, admin, '/api/v1/vendor/roles', 'POST', {
      roleKey, displayName: 'Exchange acceptance intake',
      permissions: ['POS_RETURN_VIEW', 'POS_RETURN_CREATE'], reason: fixtureReason,
    });
    expect(created.status, JSON.stringify(created.body)).toBe(201);
    role = created.body;
  }
  expect(role).toBeTruthy();

  const makerContext = await browser.newContext();
  let makerAssigned = false;
  let reviewerAssigned = false;
  try {
    const makerGrant = await apiAs(page, admin, makerRolesPath, 'PUT', {
      roleIds: [...new Set([...maker.roleIds, role!.id])], reason: fixtureReason,
    });
    expect(makerGrant.status, JSON.stringify(makerGrant.body)).toBe(200);
    makerAssigned = true;
    const reviewerGrant = await apiAs(page, admin, reviewerRegistersPath, 'PUT', {
      registerIds: [...new Set([...reviewer.registerIds, ...maker.registerIds])], reason: fixtureReason,
    });
    expect(reviewerGrant.status, JSON.stringify(reviewerGrant.body)).toBe(200);
    reviewerAssigned = true;

    const makerPage = await makerContext.newPage();
    const cashier = await signIn(makerPage, demo.cashier.username, demo.cashier.password);
    const makerSession = await openOrResume(makerPage, cashier, maker.registerIds[0]);
    const reviewerSession = await openOrResume(page, admin, reviewer.registerIds[0]);
    const suffix = randomUUID().slice(0, 8);
    const lower = await createStockedProduct(page, admin, 'LOW-' + suffix, 10);
    const higher = await createStockedProduct(page, admin, 'HIGH-' + suffix, 20);

    for (const direction of [
      { original: lower, replacement: higher, label: 'Mock collection', sign: 1 },
      { original: higher, replacement: lower, label: 'Mock refund', sign: -1 },
    ]) {
      const sold = await apiAs(makerPage, cashier, pos + '/sales', 'POST', {
        sessionId: makerSession, items: [{ productId: direction.original.id, quantity: 1 }],
        cashReceived: '100000', invoiceRequested: false,
      }, randomUUID());
      expect(sold.status, JSON.stringify(sold.body)).toBe(200);
      const intake = await apiAs(makerPage, cashier, pos + '/returns', 'POST', {
        orderId: sold.body.id, sessionId: makerSession,
        items: [{ productId: direction.original.id, quantity: 1 }],
        reason: fixtureReason, proof: 'ORIGINAL_RECEIPT', proofNote: 'Verified original receipt and item',
      }, randomUUID());
      expect(intake.status, JSON.stringify(intake.body)).toBe(200);
      const returnId: string = intake.body.id;
      const approval = await apiAs(page, admin, pos + '/returns/' + returnId + '/review', 'POST', {
        decision: 'APPROVED', reason: fixtureReason,
      });
      expect(approval.status, JSON.stringify(approval.body)).toBe(200);
      const inspection = await apiAs(page, admin, pos + '/returns/' + returnId + '/inspect', 'POST', {
        items: [{ productId: direction.original.id, condition: 'DAMAGED', disposition: 'QUARANTINE', note: fixtureReason }],
      });
      expect(inspection.status, JSON.stringify(inspection.body)).toBe(200);

      await page.goto('/vendor/pos/refunds');
      const resume = page.getByRole('button', { name: 'Resume register ' + reviewer.registerIds[0], exact: true });
      const refunds = page.getByRole('region', { name: 'Cash refunds' });
      await expect(resume.or(refunds).first()).toBeVisible();
      if (await resume.isVisible()) await resume.click();
      await expect(refunds).toBeVisible();
      await refunds.getByLabel('Inspected return ID').fill(returnId);
      await refunds.getByRole('button', { name: 'Calculate cash refund' }).click();
      await refunds.getByRole('button', { name: 'Estimate a replacement exchange' }).click();
      await refunds.getByLabel('Replacement SKU or barcode').fill(direction.replacement.sku);
      await refunds.getByRole('button', { name: 'Calculate exchange difference' }).click();
      await refunds.getByRole('button', { name: 'Reserve replacement stock' }).click();
      await refunds.getByText(/Replacement reservation/).waitFor();
      const settle = refunds.getByRole('button', { name: 'Settle mock exchange and open receipt' });
      await expect(settle).toBeDisabled();
      await refunds.getByLabel('Confirm mock exchange adjustment. No funds will move.').check();
      const settledResponse = page.waitForResponse(response => response.url().endsWith(pos + '/refunds')
        && response.request().method() === 'POST');
      await settle.click();
      const response = await settledResponse;
      expect(response.status(), await response.text()).toBe(200);
      const receipt = await response.json() as Receipt;
      expect(receipt.exchange_return_id).toBe(returnId);
      expect(receipt.exchange_difference).toBe(direction.sign * 10);
      expect(receipt.payment_mode).toBe('MOCK');
      expect(receipt.cash_received).toBe(0);

      const receiptRegion = page.getByRole('region', { name: 'Sale receipt' });
      const receiptTitle = 'Receipt ' + receipt.branch_id + '/' + receipt.receipt_number;
      await expect(receiptRegion.getByRole('heading', { name: receiptTitle })).toBeVisible();
      await expect(receiptRegion.getByText('Mock exchange receipt', { exact: true })).toBeVisible();
      await expect(receiptRegion.locator('dl div').filter({ hasText: direction.label }))
        .toContainText(Math.abs(receipt.exchange_difference).toFixed(2));
      await expect(receiptRegion.getByText(direction.replacement.name, { exact: true })).toBeVisible();

      const deniedDuplicate = await apiAs(page, admin, pos + '/refunds/quote/' + returnId +
        '?sessionId=' + encodeURIComponent(reviewerSession));
      expect(deniedDuplicate.status).toBe(409);

      await page.goto('/vendor/pos/sales-history');
      await page.getByLabel('Order reference or receipt').fill(receipt.id);
      await page.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
      await page.getByRole('button', { name: 'Open receipt ' + receipt.receipt_number, exact: true }).click();
      await expect(receiptRegion.getByRole('heading', { name: receiptTitle })).toBeVisible();
      await expect(receiptRegion.getByText(returnId, { exact: true })).toBeVisible();
      await expect(receiptRegion.locator('dl div').filter({ hasText: direction.label }))
        .toContainText(Math.abs(receipt.exchange_difference).toFixed(2));
    }
  } finally {
    await makerContext.close();
    try {
      if (makerAssigned) {
        const result = await apiAs(page, admin, makerRolesPath, 'PUT', { roleIds: maker.roleIds, reason: fixtureReason });
        expect(result.status).toBe(200);
      }
    } finally {
      if (reviewerAssigned) {
        const result = await apiAs(page, admin, reviewerRegistersPath, 'PUT', {
          registerIds: reviewer.registerIds, reason: fixtureReason,
        });
        expect(result.status).toBe(200);
      }
    }
  }
});
