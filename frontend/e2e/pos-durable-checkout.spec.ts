import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const reason = 'POS-010 durable tender acceptance';

for (const method of ['UPI', 'CARD'] as const) {
  test(`POS-010 and POS-012 recover a verified vendor ${method} and cash sale`, async ({ page, browser }) => {
    test.setTimeout(120_000);
    const otherMethod = method === 'UPI' ? 'CARD' : 'UPI';
    const merchant = 'fixture-' + method.toLowerCase() + '-terminal';
    const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
    const employees = await apiAs(page, admin, '/api/v1/vendor/employees');
    expect(employees.status).toBe(200);
    const maker = employees.body.find((row: { username: string }) => row.username === demo.cashier.username);
    const reviewer = employees.body.find((row: { username: string }) => row.username === demo.vendorAdmin.username);
    const registersPath = '/api/v1/vendor/employees/' + encodeURIComponent(reviewer.username) + '/registers';
    const settingsPath = pos + '/settings';
    const settings = await apiAs(page, admin, settingsPath);
    expect(settings.status).toBe(200);
    const { branch: _branch, version, ...original } = settings.body;
    const context = await browser.newContext();
    let registersChanged = false;
    let settingsVersion: number | undefined;
    try {
      const assigned = await apiAs(page, admin, registersPath, 'PUT', {
        registerIds: [...new Set([...reviewer.registerIds, ...maker.registerIds])], reason,
      });
      expect(assigned.status, JSON.stringify(assigned.body)).toBe(200);
      registersChanged = true;
      const configured = await apiAs(page, admin, settingsPath, 'POST', {
        ...original, expectedVersion: version, enabled: true, split: true, upi: method === 'UPI' ? merchant : null,
        card: method === 'CARD' ? merchant : null, reason,
      });
      expect(configured.status, JSON.stringify(configured.body)).toBe(200);
      settingsVersion = configured.body.version;

      const till = await context.newPage();
      const cashier = await signIn(till, demo.cashier.username, demo.cashier.password);
      const sessionId = await openOrResume(till, cashier, maker.registerIds[0]);
      const suffix = randomUUID().slice(0, 8);
      const product = await createStockedProduct(page, admin, 'POS010-' + suffix, 12, reason);
      const draftPath = pos + '/drafts';
      const reserve = (quantity: number, key = randomUUID()) => apiAs(till, cashier, draftPath, 'POST', {
        sessionId, items: [{ productId: product.id, quantity }], invoiceRequested: false,
      }, key);
      const expectAvailableStock = async (quantity: number) => {
        const stock = await apiAs(till, cashier, pos + '/catalogue/scan?code=' + encodeURIComponent(product.sku));
        expect(stock.status, JSON.stringify(stock.body)).toBe(200);
        expect(stock.body).toMatchObject({ id: product.id, quantity });
      };
      await expectAvailableStock(4);
      const draftKey = randomUUID();
      const created = await reserve(1, draftKey);
      expect(created.status, JSON.stringify(created.body)).toBe(200);
      const { id, expiresAt, items } = created.body;
      expect(Date.parse(expiresAt)).toBeGreaterThan(Date.now());
      expect(items).toMatchObject([{ productId: product.id, quantity: 1, unitPrice: 12, total: 12 }]);
      await till.reload();
      const recovered = await apiAs(till, cashier, draftPath + '/' + id);
      expect(recovered.status).toBe(200);
      expect(recovered.body).toMatchObject({ id, status: 'DRAFT', expiresAt, items });
      expect((await reserve(1, draftKey)).body).toMatchObject({ id, expiresAt, items });
      expect((await reserve(2, draftKey)).status).toBe(409);
      await expectAvailableStock(3);

      const sale = pos + '/sales/' + id;
      const tenderPath = sale + '/tenders';
      const methods = await apiAs(till, cashier, tenderPath);
      expect(methods.status).toBe(200);
      expect(methods.body.availableMethods).toEqual(['CASH', method]);
      const unavailable = await apiAs(till, cashier, tenderPath, 'POST',
        { method: otherMethod, appliedAmount: 7 }, randomUUID());
      expect(unavailable.status).toBe(409);
      expect((await apiAs(till, cashier, tenderPath)).body.tenders).toEqual([]);

      await till.goto('/vendor/pos');
      await till.getByRole('button', { name: 'Resume register ' + maker.registerIds[0], exact: true }).click();
      await till.getByRole('link', { name: 'Current Bill' }).click();
      const tenderPanel = till.getByRole('region', { name: 'Tenders for ' + id, exact: true });
      await tenderPanel.getByRole('button', { name: 'Load tender balance' }).click();
      const selector = tenderPanel.getByLabel('Tender method');
      await expect(selector.getByRole('option')).toHaveCount(2);
      await expect(selector.getByRole('option', { name: 'Cash', exact: true })).toBeAttached();
      await selector.selectOption(method);
      await tenderPanel.getByLabel('Amount applied').fill('7');

      const submitted = till.waitForResponse(response =>
        response.url().endsWith(tenderPath) && response.request().method() === 'POST');
      await tenderPanel.getByRole('button', { name: 'Prepare vendor terminal tender' }).click();
      const response = await submitted;
      expect(response.status(), await response.text()).toBe(200);
      const pending = await response.json();
      const terminalKey = response.request().headers()['idempotency-key'];
      const tender = response.request().postDataJSON();
      expect(tender).toMatchObject({ method, appliedAmount: '7' });
      const { attemptId } = pending.tenders[0];
      expect(pending).toMatchObject({ orderStatus: 'DRAFT', confirmed: 0, remaining: 12,
        tenders: [{ attemptId, method, merchantAccount: merchant, state: 'PENDING_VERIFICATION',
          mockEnabled: false, paymentAvailable: false }] });
      await expect(tenderPanel.getByText('Vendor terminal ' + merchant, { exact: false })).toBeVisible();
      await expect(tenderPanel.getByText(/External payment is awaiting independent verification/)).toBeVisible();
      await expect(selector).toBeDisabled();

      await till.reload();
      const replay = await apiAs(till, cashier, tenderPath, 'POST', tender, terminalKey);
      expect(replay.status).toBe(200);
      expect(replay.body).toEqual(pending);
      expect((await apiAs(till, cashier, tenderPath, 'POST', { ...tender, appliedAmount: 8 }, terminalKey)).status).toBe(409);

      const finalizeKey = randomUUID();
      const finalize = () => apiAs(till, cashier, sale + '/finalize', 'POST', {}, finalizeKey);
      expect((await finalize()).status).toBe(409);
      expect((await apiAs(till, cashier, sale + '/tenders', 'POST',
        { method: 'CASH', appliedAmount: 12, cashReceived: 12 }, randomUUID())).status).toBe(409);
      expect((await apiAs(till, cashier, pos + '/receipts/' + id)).status).toBe(404);

      const evidence = { attemptId, decision: 'CONFIRM', reference: method.toLowerCase() + '-' + suffix,
        evidence: 'evidence-' + suffix, reason };
      const reviewPath = pos + '/payments/review/' + id;
      expect((await apiAs(till, cashier, reviewPath, 'POST', evidence)).status).toBe(403);
      const verified = await apiAs(page, admin, reviewPath, 'POST', evidence);
      expect(verified.status, JSON.stringify(verified.body)).toBe(200);
      expect(verified.body).toMatchObject({ state: 'CONFIRMED', orderStatus: 'DRAFT', reference: evidence.reference });
      expect((await finalize()).status).toBe(409);

      const cash = { method: 'CASH', appliedAmount: 5, cashReceived: 6 };
      const cashKey = randomUUID();
      const paid = await apiAs(till, cashier, sale + '/tenders', 'POST', cash, cashKey);
      expect(paid.status, JSON.stringify(paid.body)).toBe(200);
      expect(paid.body).toMatchObject({ orderStatus: 'PAID', confirmed: 12, remaining: 0 });
      expect((await apiAs(till, cashier, sale + '/tenders', 'POST', cash, cashKey)).body).toEqual(paid.body);
      expect((await finalize()).body).toEqual(paid.body);
      expect((await finalize()).body).toEqual(paid.body);

      const receipt = await apiAs(till, cashier, pos + '/receipts/' + id);
      expect(receipt.status).toBe(200);
      expect(receipt.body).toMatchObject({ id, payment_method: 'SPLIT', payment_reference: evidence.reference,
        cash_received: 6, change_given: 1, tenders: expect.arrayContaining([
          expect.objectContaining({ method, appliedAmount: 7, reference: evidence.reference }),
          expect.objectContaining({ method: 'CASH', appliedAmount: 5 }),
        ]) });

      await till.goto('/vendor/pos/sales-history');
      await till.getByLabel('Order reference or receipt').fill(id);
      await till.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
      await till.getByRole('button', { name: 'Open receipt ' + receipt.body.receipt_number, exact: true }).click();
      await expect(till.getByRole('region', { name: 'Sale receipt' })
        .getByText('Terminal payment reference: ' + evidence.reference, { exact: true })).toBeVisible();

      await expectAvailableStock(3);
      const adminSession = await openOrResume(page, admin, reviewer.registerIds[0]);
      const reserveRemaining = () => apiAs(page, admin, draftPath, 'POST', {
        sessionId: adminSession, items: [{ productId: product.id, quantity: 3 }], invoiceRequested: false,
      }, randomUUID());
      const remaining = await reserveRemaining();
      expect(remaining.status, JSON.stringify(remaining.body)).toBe(200);
      const cancelled = await apiAs(page, admin, draftPath + '/' + remaining.body.id + '/cancel', 'POST', { reason });
      expect(cancelled.status, JSON.stringify(cancelled.body)).toBe(200);
      await expectAvailableStock(3);
      const replacement = await reserveRemaining();
      expect(replacement.status, JSON.stringify(replacement.body)).toBe(200);
      expect((await apiAs(page, admin, draftPath + '/' + replacement.body.id + '/cancel', 'POST', { reason })).status).toBe(200);
    } finally {
      await context.close();
      try {
        if (settingsVersion !== undefined) {
          const restored = await apiAs(page, admin, settingsPath, 'POST', {
            ...original, expectedVersion: settingsVersion, reason,
          });
          expect(restored.status, JSON.stringify(restored.body)).toBe(200);
        }
      } finally {
        if (registersChanged) {
          expect((await apiAs(page, admin, registersPath, 'PUT', { registerIds: reviewer.registerIds, reason })).status).toBe(200);
        }
      }
    }
  });
}
