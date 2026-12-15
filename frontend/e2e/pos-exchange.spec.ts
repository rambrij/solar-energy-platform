import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const fixtureReason = 'POS exchange browser acceptance';

type Employee = { username: string; roleIds: number[]; registerIds: number[] };
type Receipt = {
  id: string;
  branch_id: number;
  receipt_number: number;
  exchange_return_id: string;
  exchange_difference: number;
  payment_mode: string;
  cash_received: number;
};

test('POS exchange settlement, receipt recovery and physical cash refund reconciliation', async ({ page, browser }) => {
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
    const lower = await createStockedProduct(page, admin, 'E2E-EXCHANGE-LOW-' + suffix, 10, fixtureReason);
    const higher = await createStockedProduct(page, admin, 'E2E-EXCHANGE-HIGH-' + suffix, 20, fixtureReason);

    for (const direction of [
      { original: lower, exchange: { replacement: higher, label: 'Mock collection', sign: 1 } },
      { original: higher, exchange: { replacement: lower, label: 'Mock refund', sign: -1 } },
      { original: lower, exchange: null },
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
      const sessionBadge = page.locator('.workspace-session-strip .badge');
      await expect(refunds).toBeVisible();
      // The refund section can render before SessionStart has loaded the assigned
      // sessions. Wait for either an already-active session or the resume action;
      // do not mistake the visible refund form for an active paying register.
      await expect.poll(async () =>
        (await sessionBadge.textContent())?.trim() === 'Session OPEN' ||
        await resume.isVisible().catch(() => false)
      ).toBe(true);
      if (await resume.isVisible()) await resume.click();
      await expect(sessionBadge).toHaveText('Session OPEN');
      await refunds.getByLabel('Inspected return ID').fill(returnId);
      const calculateRefund = refunds.getByRole('button', { name: 'Calculate cash refund' });
      await expect(calculateRefund).toBeEnabled();
      await calculateRefund.click();
      if (!direction.exchange) {
        const payingDrawer = pos + '/sessions/' + reviewerSession + '/reconciliation';
        const salesDrawer = pos + '/sessions/' + makerSession + '/reconciliation';
        const funding = await apiAs(page, admin, pos + '/sales', 'POST', {
          sessionId: reviewerSession, items: [{ productId: higher.id, quantity: 1 }],
          cashReceived: '30', invoiceRequested: false,
        }, randomUUID());
        expect(funding.status, JSON.stringify(funding.body)).toBe(200);
        const before = await apiAs(page, admin, payingDrawer);
        const seller = await apiAs(makerPage, cashier, salesDrawer);
        expect(before.status).toBe(200);
        expect(seller.status).toBe(200);
        await refunds.getByLabel('Cash refund reason').fill(fixtureReason);
        await refunds.getByLabel(/confirm cash was handed to the buyer once/).check();
        const refundResponse = page.waitForResponse(response => response.url().endsWith(pos + '/refunds')
          && response.request().method() === 'POST');
        await refunds.getByRole('button', { name: 'Approve & record cash handover' }).click();
        const response = await refundResponse;
        expect(response.status(), await response.text()).toBe(200);
        expect(await response.json()).toMatchObject({ amount: 10 });
        const retried = await apiAs(page, admin, pos + '/refunds', 'POST', response.request().postDataJSON(),
          response.request().headers()['idempotency-key']);
        expect(retried.status).toBe(200);
        const after = await apiAs(page, admin, payingDrawer);
        expect(after.status).toBe(200);
        const expectedCash = Number((before.body.expectedCash - 10).toFixed(2));
        const cashRefunds = Number((before.body.cashRefunds + 10).toFixed(2));
        expect(after.body).toMatchObject({
          cashRefunds,
          expectedCash,
          cashReceived: before.body.cashReceived,
          changeGiven: before.body.changeGiven,
        });
        expect((await apiAs(makerPage, cashier, salesDrawer)).body).toEqual(seller.body);
        await page.goto('/vendor/pos/register');
        const drawer = page.getByRole('region', { name: 'Cash drawer' });
        await expect(drawer.getByText('Cash refunds paid', { exact: true }).locator('+ dd'))
          .toHaveText(cashRefunds.toFixed(2));
        await expect(drawer.getByText('Expected drawer cash', { exact: true }).locator('+ dd'))
          .toHaveText(expectedCash.toFixed(2));
        continue;
      }
      const { replacement, label, sign } = direction.exchange;
      await refunds.getByRole('button', { name: 'Estimate a replacement exchange' }).click();
      await refunds.getByLabel('Replacement SKU or barcode').fill(replacement.sku);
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
      expect(receipt.exchange_difference).toBe(sign * 10);
      expect(receipt.payment_mode).toBe('MOCK');
      expect(receipt.cash_received).toBe(0);

      const receiptRegion = page.getByRole('region', { name: 'Sale receipt' });
      const receiptTitle = 'Receipt ' + receipt.branch_id + '/' + receipt.receipt_number;
      await expect(receiptRegion.getByRole('heading', { name: receiptTitle })).toBeVisible();
      await expect(receiptRegion.getByText('Mock exchange receipt', { exact: true })).toBeVisible();
      await expect(receiptRegion.locator('dl div').filter({ hasText: label }))
        .toContainText(Math.abs(receipt.exchange_difference).toFixed(2));
      await expect(receiptRegion.getByText(replacement.name, { exact: true })).toBeVisible();

      const deniedDuplicate = await apiAs(page, admin, pos + '/refunds/quote/' + returnId +
        '?sessionId=' + encodeURIComponent(reviewerSession));
      expect(deniedDuplicate.status).toBe(409);

      await page.goto('/vendor/pos/sales-history');
      await page.getByLabel('Order reference or receipt').fill(receipt.id);
      await page.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
      await page.getByRole('button', { name: 'Open receipt ' + receipt.receipt_number, exact: true }).click();
      await expect(receiptRegion.getByRole('heading', { name: receiptTitle })).toBeVisible();
      await expect(receiptRegion.getByText(returnId, { exact: true })).toBeVisible();
      await expect(receiptRegion.locator('dl div').filter({ hasText: label }))
        .toContainText(Math.abs(receipt.exchange_difference).toFixed(2));
    }
  } finally {
    try {
      await makerContext.close();
    } finally {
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
  }
});
