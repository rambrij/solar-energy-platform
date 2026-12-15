import { randomUUID } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume, openWorkspaceLink } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const reason = 'POS-010 durable tender acceptance';

for (const method of ['UPI', 'CARD'] as const) {
  test(`POS-010 and POS-012 recover an unknown vendor ${method} tender (POS-015)${method === 'CARD' ? ' and verify POS-017 credential rejection and POS-013/POS-014 totals' : ''}`, async ({ page, browser }) => {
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
    let cleanupPage: Page | undefined;
    let cleanupToken: string | undefined;
    let draftId: string | undefined;
    try {
      const assigned = await apiAs(page, admin, registersPath, 'PUT', {
        registerIds: [...new Set([...reviewer.registerIds, ...maker.registerIds])], reason,
      });
      expect(assigned.status, JSON.stringify(assigned.body)).toBe(200);
      registersChanged = true;
      if (method === 'CARD') {
        for (const leaked of [
          { card: 'cvv2_987' }, { upi: 'sk_test_POS017Synthetic' },
          { reason: 'Synthetic PIN-987 example' },
        ]) {
          const rejected = await apiAs(page, admin, settingsPath, 'POST', {
            ...original, expectedVersion: version, reason, ...leaked,
          });
          expect(rejected.status).toBe(400);
          expect(JSON.stringify(rejected.body)).not.toMatch(/cvv2_987|sk_test_POS017Synthetic|PIN-987/);
        }
        expect((await apiAs(page, admin, settingsPath)).body).toEqual(settings.body);
      }
      const configured = await apiAs(page, admin, settingsPath, 'POST', {
        ...original, expectedVersion: version, enabled: true, split: true, upi: method === 'UPI' ? merchant : null,
        card: method === 'CARD' ? merchant : null, reason,
      });
      expect(configured.status, JSON.stringify(configured.body)).toBe(200);
      settingsVersion = configured.body.version;

      const reportPath = pos + '/reports/sales?channel=IN_STORE';
      const beforeTenders = await apiAs(page, admin, reportPath);
      expect(beforeTenders.status).toBe(200);
      const till = await context.newPage();
      cleanupPage = till;
      const cashier = await signIn(till, demo.cashier.username, demo.cashier.password);
      cleanupToken = cashier;
      const sessionId = await openOrResume(till, cashier, maker.registerIds[0]);
      const suffix = randomUUID().slice(0, 8);
      const providerReference = 'merchant-ref-' + method.toLowerCase() + '-' + suffix;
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
      draftId = id;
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
      await openWorkspaceLink(till, 'Current Bill');
      const tenderPanel = till.getByRole('region', { name: 'Tenders for ' + id, exact: true });
      await tenderPanel.getByRole('button', { name: 'Load tender balance' }).click();
      const selector = tenderPanel.getByLabel('Tender method');
      await expect(selector.getByRole('option')).toHaveCount(2);
      await expect(selector.getByRole('option', { name: 'Cash', exact: true })).toBeAttached();
      await selector.selectOption(method);
      await tenderPanel.getByLabel('Amount applied').fill('7');
      await tenderPanel.getByLabel('Vendor UPI / card-terminal reference').fill(providerReference);

      const submitted = till.waitForResponse(response =>
        response.url().endsWith(tenderPath) && response.request().method() === 'POST');
      await tenderPanel.getByRole('button', { name: 'Record vendor terminal reference', exact: true }).click();
      const response = await submitted;
      expect(response.status(), await response.text()).toBe(200);
      const pending = await response.json();
      const terminalKey = response.request().headers()['idempotency-key'];
      const tender = response.request().postDataJSON();
      expect(tender).toMatchObject({ method, appliedAmount: '7', providerReference });
      const { attemptId } = pending.tenders[0];
      expect(pending).toMatchObject({ orderStatus: 'DRAFT', confirmed: 0, remaining: 12,
        tenders: [{ attemptId, method, merchantAccount: merchant, state: 'PENDING_VERIFICATION',
          mockEnabled: false, paymentAvailable: false, currency: original.currency }] });
      await expect(tenderPanel.getByText('Vendor terminal ' + merchant, { exact: false })).toBeVisible();
      await expect(tenderPanel.getByText(/External payment is awaiting independent verification/)).toBeVisible();
      await expect(selector).toBeDisabled();
      await tenderPanel.getByRole('button', { name: 'Mark ' + method + ' outcome unknown' }).click();
      await expect(tenderPanel.getByText(new RegExp(method + ' · UNKNOWN_RECONCILIATION_REQUIRED'))).toBeVisible();
      await expect(selector).toBeDisabled();

      if (method === 'UPI') {
        const rotated = await apiAs(page, admin, settingsPath, 'POST', {
          ...original, expectedVersion: settingsVersion, enabled: true, split: true,
          upi: 'fixture-upi-rotated', card: null, reason,
        });
        expect(rotated.status, JSON.stringify(rotated.body)).toBe(200);
        settingsVersion = rotated.body.version;
        const foreignContext = await browser.newContext();
        try {
          const visitor = await foreignContext.newPage();
          const foreignAdmin = await signIn(visitor, demo.vendorBAdmin.username, demo.vendorBAdmin.password);
          const foreignReview = await apiAs(visitor, foreignAdmin, pos + '/payments/review/' + id);
          expect(foreignReview.status).toBe(404);
        } finally {
          await foreignContext.close();
        }
      }

      await till.reload();
      const replay = await apiAs(till, cashier, tenderPath, 'POST', tender, terminalKey);
      expect(replay.status).toBe(200);
      expect(replay.body).toMatchObject({ orderStatus: 'DRAFT', confirmed: 0,
        tenders: [{ attemptId, state: 'UNKNOWN_RECONCILIATION_REQUIRED' }] });
      expect((await apiAs(till, cashier, tenderPath, 'POST', { ...tender, appliedAmount: 8 }, terminalKey)).status).toBe(409);

      const finalizeKey = randomUUID();
      const finalize = () => apiAs(till, cashier, sale + '/finalize', 'POST', {}, finalizeKey);
      expect((await finalize()).status).toBe(409);
      expect((await apiAs(till, cashier, tenderPath, 'POST', { method, appliedAmount: 7 }, randomUUID())).status).toBe(409);
      expect((await apiAs(till, cashier, sale + '/tenders', 'POST',
        { method: 'CASH', appliedAmount: 12, cashReceived: 12 }, randomUUID())).status).toBe(409);
      expect((await apiAs(till, cashier, pos + '/receipts/' + id)).status).toBe(404);

      const evidence = { attemptId, decision: 'CONFIRM', reference: method.toLowerCase() + '-' + suffix,
        evidence: 'evidence-' + suffix, reason };
      const reviewPath = pos + '/payments/review/' + id;
      expect((await apiAs(till, cashier, reviewPath, 'POST', evidence)).status).toBe(403);
      const unresolved = await apiAs(page, admin, pos + '/payments/awaiting-review');
      expect(unresolved.status).toBe(200);
      expect(unresolved.body).toContainEqual(expect.objectContaining({
        attemptId, state: 'UNKNOWN_RECONCILIATION_REQUIRED',
      }));
      if (method === 'CARD') {
        const invalidEvidence = 'cvc2_987';
        const rejected = await apiAs(page, admin, reviewPath, 'POST', { ...evidence, evidence: invalidEvidence });
        expect(rejected.status).toBe(400);
        expect(JSON.stringify(rejected.body)).not.toContain(invalidEvidence);
        const unchanged = await apiAs(page, admin, reviewPath);
        expect(unchanged.body).toMatchObject({ state: 'UNKNOWN_RECONCILIATION_REQUIRED', evidenceReference: null });

        await page.goto('/vendor/pos/terminal-verification');
        const review = page.getByRole('region', { name: 'Supervisor terminal verification' });
        await review.getByLabel('Terminal order reference').fill(id);
        await review.getByRole('button', { name: 'Find terminal tender' }).click();
        await review.getByLabel('Verified outcome').selectOption('CONFIRM');
        await review.getByLabel('Provider / terminal result reference').fill(evidence.reference);
        await review.getByLabel('Independent evidence reference').fill(invalidEvidence);
        await review.getByLabel('Verification reason').fill(reason);
        await page.evaluate(() => {
          const original = Storage.prototype.setItem;
          Storage.prototype.setItem = function (key, value) {
            if (value.includes('cvc2_987')) throw new Error('Rejected evidence reached browser storage');
            return original.call(this, key, value);
          };
        });
        await review.getByRole('button', { name: 'Submit independent verification' }).click();
        await expect(review.getByRole('alert')).toContainText('without payment credentials');
        await expect(review.getByLabel('Independent evidence reference')).toHaveValue('');
        expect(await page.evaluate(() => sessionStorage.getItem('pos-terminal-review-v1'))).toBeNull();
        expect((await apiAs(page, admin, reviewPath)).body.evidenceReference).toBeNull();
      }
      const verified = await apiAs(page, admin, reviewPath, 'POST', evidence);
      expect(verified.status, JSON.stringify(verified.body)).toBe(200);
      expect(verified.body).toMatchObject({ state: 'CONFIRMED', orderStatus: 'DRAFT', reference: evidence.reference,
        reviewedBy: demo.vendorAdmin.username, evidenceReference: evidence.evidence, reviewReason: reason });
      expect(Number.isFinite(Date.parse(verified.body.reviewedAt))).toBe(true);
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

      const afterTenders = await apiAs(page, admin, reportPath);
      expect(afterTenders.status).toBe(200);
      for (const [type, amount] of [['CASH', 5], [method, 7]] as const) {
        const before = beforeTenders.body.tenderTotals.find((row: { method: string }) => row.method === type);
        const after = afterTenders.body.tenderTotals.find((row: { method: string }) => row.method === type);
        expect(after).toMatchObject({ tenders: (before?.tenders ?? 0) + 1,
          appliedAmount: Math.round((before?.appliedAmount ?? 0) * 100 + amount * 100) / 100 });
      }
      expect(afterTenders.body.tenderTotals.some((row: { method: string }) => row.method === 'ONLINE_GATEWAY')).toBe(false);

      const audit = await apiAs(page, admin, reviewPath);
      expect(audit.status).toBe(200);
      expect(audit.body).toMatchObject({ attemptId, method, state: 'CONFIRMED', merchantAccount: merchant, currency: original.currency,
        reviewedAt: verified.body.reviewedAt, reviewReason: reason });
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

      if (method === 'CARD') {
        const setSplit = async (split: boolean) => {
          const updated = await apiAs(page, admin, settingsPath, 'POST', {
            ...original, expectedVersion: settingsVersion, enabled: true, upi: null, card: merchant, split, reason,
          });
          expect(updated.status, JSON.stringify(updated.body)).toBe(200);
          settingsVersion = updated.body.version;
        };
        const drawerPath = pos + '/sessions/' + sessionId + '/reconciliation';
        const cashierDrawer = async () => {
          const response = await apiAs(till, cashier, drawerPath);
          expect(response.status, JSON.stringify(response.body)).toBe(200);
          return response.body;
        };
        const before = await cashierDrawer();
        const reviewerDrawerPath = pos + '/sessions/' + adminSession + '/reconciliation';
        const reviewerBefore = await apiAs(page, admin, reviewerDrawerPath);
        expect(reviewerBefore.status).toBe(200);
        expect((await apiAs(till, cashier, reviewerDrawerPath)).status).toBe(404);
        const plus = (amount: number, delta: number) => Math.round(amount * 100 + delta * 100) / 100;
        const expectDrawer = async (received: number, change: number, applied: number) => {
          const drawer = await cashierDrawer();
          expect(drawer).toMatchObject({
            sessionId,
            cashReceived: plus(before.cashReceived, received),
            changeGiven: plus(before.changeGiven, change),
            cashApplied: plus(before.cashApplied, applied),
            expectedCash: plus(before.expectedCash, applied),
          });
          return drawer;
        };
        await setSplit(false);
        const taxedProduct = await createStockedProduct(page, admin, 'POS013-' + suffix, 7.49, reason, { taxRate: 9.2 });
        const reserved = await apiAs(till, cashier, draftPath, 'POST', {
          sessionId, items: [{ productId: taxedProduct.id, quantity: 1 }], invoiceRequested: false,
        }, randomUUID());
        expect(reserved.status, JSON.stringify(reserved.body)).toBe(200);
        expect(reserved.body).toMatchObject({ total: 8.18, items: [{ unitPrice: 7.49, tax: 0.69 }] });
        const roundedSale = pos + '/sales/' + reserved.body.id;
        const status = () => apiAs(till, cashier, roundedSale + '/tenders');
        const record = (body: { method: string; appliedAmount: string; cashReceived?: string }) =>
          apiAs(till, cashier, roundedSale + '/tenders', 'POST', body, randomUUID());
        const complete = () => apiAs(till, cashier, roundedSale + '/finalize', 'POST', {}, randomUUID());
        const firstCash = { method: 'CASH', appliedAmount: '3.18', cashReceived: '4.01' };
        expect((await status()).body).toMatchObject({ splitEnabled: false, remaining: 8.18 });
        expect((await record(firstCash)).status).toBe(409);
        expect((await status()).body.tenders).toEqual([]);

        await setSplit(true);
        expect((await record({ ...firstCash, appliedAmount: '3.181' })).status).toBe(400);
        const over = await record({ ...firstCash, appliedAmount: '8.19', cashReceived: '9' });
        expect(over.status).toBe(409);
        expect(over.body.code).toBe('PAYMENT_TOTAL_MISMATCH');

        await till.goto('/vendor/pos/current-sale');
        const roundedPanel = till.getByRole('region', { name: 'Tenders for ' + reserved.body.id, exact: true });
        await roundedPanel.getByRole('button', { name: 'Load tender balance' }).click();
        await roundedPanel.getByLabel('Amount applied').fill(firstCash.appliedAmount);
        await roundedPanel.getByLabel('Tender cash received').fill(firstCash.cashReceived);
        await expect(roundedPanel.getByText('Change 0.83', { exact: true })).toBeVisible();
        const cashResponse = till.waitForResponse(response =>
          response.url().endsWith(roundedSale + '/tenders') && response.request().method() === 'POST');
        await roundedPanel.getByRole('button', { name: 'Record received cash' }).click();
        const cashRequest = (await cashResponse).request();
        await expect(roundedPanel.getByText('DRAFT · Paid 3.18 · Remaining 5.00', { exact: true })).toBeVisible();
        expect((await complete()).status).toBe(409);
        await expectDrawer(4.01, 0.83, 3.18);
        const cashReplay = await apiAs(till, cashier, roundedSale + '/tenders', 'POST',
          cashRequest.postDataJSON(), cashRequest.headers()['idempotency-key']);
        expect(cashReplay.status).toBe(200);
        await expectDrawer(4.01, 0.83, 3.18);

        const pendingCard = await record({ method, appliedAmount: '5.00' });
        expect(pendingCard.status, JSON.stringify(pendingCard.body)).toBe(200);
        expect(pendingCard.body).toMatchObject({ orderStatus: 'DRAFT', confirmed: 3.18, remaining: 5 });
        expect((await complete()).status).toBe(409);
        expect((await record({ method: 'CASH', appliedAmount: '5', cashReceived: '5.01' })).status).toBe(409);
        const cardAttempt = pendingCard.body.tenders.find((row: { method: string }) => row.method === method);
        expect(cardAttempt.state).toBe('PENDING_VERIFICATION');
        const failed = await apiAs(page, admin, pos + '/payments/review/' + reserved.body.id, 'POST', {
          attemptId: cardAttempt.attemptId, decision: 'FAIL', reference: 'failed-' + suffix,
          evidence: 'declined-' + suffix, reason,
        });
        expect(failed.status, JSON.stringify(failed.body)).toBe(200);
        expect(failed.body).toMatchObject({ state: 'FAILED', orderStatus: 'DRAFT' });
        expect((await status()).body).toMatchObject({ confirmed: 3.18, remaining: 5 });
        await expectDrawer(4.01, 0.83, 3.18);
        expect((await complete()).status).toBe(409);

        const settled = await record({ method: 'CASH', appliedAmount: '5', cashReceived: '5.01' });
        expect(settled.status, JSON.stringify(settled.body)).toBe(200);
        expect(settled.body).toMatchObject({ orderStatus: 'PAID', confirmed: 8.18, remaining: 0 });
        const saved = await apiAs(till, cashier, pos + '/receipts/' + reserved.body.id);
        expect(saved.status).toBe(200);
        expect(saved.body).toMatchObject({ total: 8.18, cash_received: 9.02, change_given: 0.84 });
        expect(saved.body.tenders).toHaveLength(2);
        for (const tender of saved.body.tenders) {
          expect(tender.collectedBy).toBe(demo.cashier.username);
          expect(Number.isFinite(Date.parse(tender.collectedAt))).toBe(true);
        }
        await page.goto('/vendor/pos/terminal-verification');
        const reconciliation = page.getByRole('region', { name: 'Supervisor terminal verification' });
        await reconciliation.getByLabel('Terminal order reference').fill(reserved.body.id);
        await reconciliation.getByLabel('Terminal attempt reference (optional)').fill(cardAttempt.attemptId);
        await reconciliation.getByRole('button', { name: 'Find terminal tender' }).click();
        await expect(reconciliation.getByText('Verified by ' + demo.vendorAdmin.username, { exact: false }))
          .toContainText('Evidence declined-' + suffix + ' · Result failed-' + suffix + ' · Reason ' + reason);
        await expect(reconciliation.getByText('CARD · FAILED · 5.00 ' + original.currency, { exact: false })).toBeVisible();
        await expect(reconciliation.getByLabel('Verified outcome')).toBeDisabled();

        const afterFailedTender = await apiAs(page, admin, reportPath);
        expect(afterFailedTender.status).toBe(200);
        const methodTotal = (rows: { method: string }[], type: string) => rows.find(row => row.method === type);
        expect(methodTotal(afterFailedTender.body.tenderTotals, 'CARD'))
          .toEqual(methodTotal(afterTenders.body.tenderTotals, 'CARD'));
        const after = await expectDrawer(9.02, 0.84, 8.18);
        expect((await apiAs(page, admin, reviewerDrawerPath)).body).toEqual(reviewerBefore.body);
        await till.goto('/vendor/pos/register');
        const drawerView = till.getByRole('region', { name: 'Cash drawer' });
        await expect(drawerView.locator('dt').filter({ hasText: /^Cash applied to sales$/ }).locator('xpath=following-sibling::dd[1]'))
          .toHaveText(after.cashApplied.toFixed(2));
        await expect(drawerView.locator('dt').filter({ hasText: /^Expected drawer cash$/ }).locator('xpath=following-sibling::dd[1]'))
          .toHaveText(after.expectedCash.toFixed(2));
        expect(saved.body.tenders).toEqual(expect.arrayContaining([
          expect.objectContaining({ method: 'CASH', appliedAmount: 3.18, cashReceived: 4.01, changeGiven: 0.83 }),
          expect.objectContaining({ method: 'CASH', appliedAmount: 5, cashReceived: 5.01, changeGiven: 0.01 }),
        ]));
      }
    } finally {
      // Clean only a test-owned unpaid reservation that has no tender attempt.
      // Never cancel a sale with a pending or uncertain external-payment result.
      try {
        if (draftId && cleanupPage && cleanupToken) {
          const [savedDraft, savedTenders] = await Promise.all([
            apiAs(cleanupPage, cleanupToken, pos + '/drafts/' + draftId),
            apiAs(cleanupPage, cleanupToken, pos + '/sales/' + draftId + '/tenders'),
          ]);
          if (savedDraft.status === 200 && savedDraft.body.status === 'DRAFT'
              && savedTenders.status === 200 && savedTenders.body.tenders?.length === 0) {
            const cancelled = await apiAs(cleanupPage, cleanupToken,
              pos + '/drafts/' + draftId + '/cancel', 'POST', { reason });
            expect.soft(cancelled.status, JSON.stringify(cancelled.body)).toBe(200);
          }
        }
      } catch {
        // Preserve the primary assertion; never erase an uncertain tender during cleanup.
      }
      try {
        await context.close();
      } finally {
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
    }
  });
}
