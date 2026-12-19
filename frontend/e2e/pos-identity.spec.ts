import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const vendor = '/api/v1/vendor';
const reason = 'POS-019 cashier attribution acceptance';

test('POS-019 through POS-025 cover cashier identity, shift review, reopening and audited drawer access', async ({ page, browser, request }) => {
  test.setTimeout(120_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const staff = await apiAs(page, admin, vendor + '/employees');
  expect(staff.status).toBe(200);
  const manager = staff.body.find((row: { username: string }) => row.username === demo.vendorAdmin.username);
  const suffix = randomUUID().slice(0, 8);
  const username = 'pos019-' + suffix + '@somya.local';
  const password = 'Pos019-Individual-' + suffix;
  const employee = vendor + '/employees/' + encodeURIComponent(username);
  const role = await apiAs(page, admin, vendor + '/roles', 'POST', {
    roleKey: 'pos019-' + suffix, displayName: 'Cashier acceptance ' + suffix, reason,
    permissions: ['POS_VIEW', 'POS_SESSION_OPEN', 'POS_SALE_CREATE', 'POS_TENDER_CASH_RECORD',
      'POS_RECEIPT_VIEW', 'POS_CASH_IN', 'POS_SESSION_CLOSE'],
  });
  expect(role.status, JSON.stringify(role.body)).toBe(201);
  const roleIds = [role.body.id];
  const created = await apiAs(page, admin, vendor + '/employees', 'POST', {
    username, branchId: manager.branchId, roleId: role.body.id, reason,
  });
  expect(created.status).toBe(201);
  const register = await apiAs(page, admin, pos + '/registers', 'POST', { reason });
  expect(register.status, JSON.stringify(register.body)).toBe(200);
  const backupRegister = await apiAs(page, admin, pos + '/registers', 'POST', { reason });
  expect(backupRegister.status, JSON.stringify(backupRegister.body)).toBe(200);
  const registerIds = [register.body.id, backupRegister.body.id];
  const context = await browser.newContext();
  const till = await context.newPage();
  const countContext = await browser.newContext();
  let disabled = false;
  let reviewRegisterAssigned = false;
  const managerRegisters = vendor + '/employees/' + encodeURIComponent(manager.username) + '/registers';
  try {
    const anonymousPost = async (path: string, data: unknown) => {
      const csrf = await request.get('/api/v1/auth/csrf');
      expect(csrf.ok()).toBe(true);
      return request.post(path, { data, headers: { 'X-XSRF-TOKEN': (await csrf.json()).token } });
    };
    expect((await anonymousPost('/api/v1/auth/invitations/accept', {
      token: created.body.invitationToken, password,
    })).status()).toBe(200);
    const cashier = await signIn(till, username, password);
    expect((await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: 10,
    })).status).toBe(404);

    const assigned = await apiAs(page, admin, employee + '/registers', 'PUT', { registerIds, reason });
    expect(assigned.status, JSON.stringify(assigned.body)).toBe(200);
    const directory = await apiAs(till, cashier, pos + '/registers?page=0&size=12');
    expect(directory.status).toBe(200);
    expect(directory.body.items.map((row: { id: number }) => row.id)).toEqual(registerIds);

    expect((await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: -1,
    })).status).toBe(400);
    const opened = await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: 10,
    });
    expect(opened.status, JSON.stringify(opened.body)).toBe(200);
    const sessionId = opened.body.id;
    const session = pos + '/sessions/' + sessionId;
    const duplicate = await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: 99,
    });
    expect(duplicate.status).toBe(409);
    expect((await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: backupRegister.body.id, openingFloat: 20,
    })).status).toBe(403);
    const savedShift = await apiAs(till, cashier, session);
    expect(savedShift.body).toMatchObject({ id: sessionId, registerId: register.body.id, openingFloat: 10, state: 'OPEN' });
    expect((await apiAs(page, admin, session)).status).toBe(404);
    expect((await apiAs(page, admin, session + '/resume', 'POST', {})).status).toBe(404);

    const product = await createStockedProduct(page, admin, 'POS019-' + suffix, 12, reason);
    const sale = { sessionId, items: [{ productId: product.id, quantity: 1 }], cashReceived: '15', invoiceRequested: false };
    expect((await apiAs(page, admin, pos + '/sales', 'POST', sale, randomUUID())).status).toBe(404);
    expect((await apiAs(till, cashier, pos + '/sales', 'POST',
      { ...sale, cashier: demo.vendorAdmin.username }, randomUUID())).status).toBe(400);
    const receipt = await apiAs(till, cashier, pos + '/sales', 'POST', sale, randomUUID());
    expect(receipt.status, JSON.stringify(receipt.body)).toBe(200);
    expect(receipt.body.tenders).toMatchObject([{ method: 'CASH', appliedAmount: 12, collectedBy: username }]);

    const moved = await apiAs(till, cashier, session + '/cash-movements', 'POST',
      { type: 'CASH_IN', amount: '2.05', reason }, randomUUID());
    expect(moved.status, JSON.stringify(moved.body)).toBe(200);
    const movementPath = session + '/cash-movements';
    for (const type of ['CASH_OUT', 'SAFE_DROP']) {
      const denied = await apiAs(till, cashier, movementPath, 'POST', { type, amount: '1', reason }, randomUUID());
      expect(denied.status).toBe(403);
    }
    const removalRole = await apiAs(page, admin, vendor + '/roles', 'POST', {
      roleKey: 'pos021-' + suffix, displayName: 'Drawer removals ' + suffix, reason,
      permissions: ['POS_CASH_OUT', 'POS_SAFE_DROP'],
    });
    expect(removalRole.status).toBe(201);
    expect((await apiAs(page, admin, employee + '/roles', 'PUT', {
      roleIds: [...roleIds, removalRole.body.id], reason,
    })).status).toBe(200);

    await till.goto('/vendor/pos');
    await expect(till.getByText('Resume or close your current shift before opening another register.')).toBeVisible();
    await expect(till.getByRole('button', { name: 'Open session', exact: true })).toBeDisabled();
    await till.getByRole('button', { name: 'Resume register ' + register.body.id, exact: true }).click();
    await expect(till.getByText('Cashier ' + username, { exact: true })).toBeVisible();

    await till.goto('/vendor/pos/register');
    const drawer = till.getByRole('region', { name: 'Cash drawer' });
    for (const [type, amount] of [['CASH_OUT', '1.50'], ['SAFE_DROP', '2.00']]) {
      await drawer.getByRole('button', { name: 'Record a cash movement' }).click();
      await drawer.getByLabel('Movement type').selectOption(type);
      await drawer.getByLabel('Movement amount').fill(amount);
      await drawer.getByLabel('Movement reason').fill(reason);
      const posted = till.waitForResponse(response => response.url().endsWith(movementPath) && response.request().method() === 'POST');
      await drawer.getByRole('button', { name: 'Record cash movement', exact: true }).click();
      const response = await posted;
      expect(response.status()).toBe(200);
      const saved = await response.json();
      expect(saved).toMatchObject({ movement_type: type, cashier: username, amount: Number(amount), reason });
      expect(saved.created_at).toBeTruthy();
      await expect(drawer.getByText('Cash movement recorded.')).toBeVisible();
      const key = response.request().headers()['idempotency-key'];
      const body = response.request().postDataJSON();
      const replay = await apiAs(till, cashier, movementPath, 'POST', body, key);
      expect(replay.status).toBe(200);
      expect(replay.body).toEqual(saved);
      expect((await apiAs(till, cashier, movementPath, 'POST', { ...body, amount: '3' }, key)).status).toBe(409);
    }
    const reconciliation = await apiAs(till, cashier, session + '/reconciliation');
    expect(reconciliation.status).toBe(200);
    expect(reconciliation.body).toMatchObject({ sessionId, openingFloat: 10, cashReceived: 15, changeGiven: 3,
      cashApplied: 12, cashIn: 2.05, cashOut: 1.5, safeDrops: 2, cashRefunds: 0,
      expectedCash: 20.55, movements: expect.arrayContaining([
        expect.objectContaining({ cashier: username, movement_type: 'CASH_IN', amount: 2.05, reason }),
      ]) });
    expect(reconciliation.body.movements).toHaveLength(3);

    const revoked = await apiAs(page, admin, employee + '/disable', 'POST', { reason });
    expect(revoked.status, JSON.stringify(revoked.body)).toBe(200);
    disabled = true;
    expect((await apiAs(till, cashier, session)).status).toBe(401);
    const deniedLogin = await anonymousPost('/api/v1/auth/login', {
      username, password, actorType: 'VENDOR', tenantId: 910001,
    });
    expect(deniedLogin.status()).toBe(401);
    expect((await apiAs(page, admin, employee + '/registers', 'PUT', { registerIds, reason })).status).toBe(409);
    expect((await apiAs(page, admin, employee + '/roles', 'PUT', { roleIds, reason })).status).toBe(409);
    const reactivated = await apiAs(page, admin, employee + '/reactivate', 'POST', { roleIds, reason });
    expect(reactivated.status, JSON.stringify(reactivated.body)).toBe(200);
    disabled = false;
    expect(reactivated.body).toMatchObject({ enabled: true, roleIds, registerIds: [] });
    const freshLogin = await anonymousPost('/api/v1/auth/login', { username, password, actorType: 'VENDOR', tenantId: 910001 });
    expect(freshLogin.status()).toBe(200);
    const fresh = (await freshLogin.json()).accessToken;
    expect((await apiAs(till, fresh, session)).status).toBe(404);
    expect((await apiAs(page, admin, employee + '/registers', 'PUT', { registerIds, reason })).status).toBe(200);
    const restored = await apiAs(till, fresh, session + '/reconciliation');
    expect(restored.status).toBe(200);
    expect(restored.body).toEqual(reconciliation.body);

    const extraRole = await apiAs(page, admin, vendor + '/roles', 'POST', {
      roleKey: 'pos020-multi-' + suffix, displayName: 'Additional register ' + suffix, reason,
      permissions: ['POS_SESSION_OPEN_MULTIPLE', 'POS_SHIFT_VARIANCE_APPROVE'],
    });
    expect(extraRole.status, JSON.stringify(extraRole.body)).toBe(201);
    expect((await apiAs(page, admin, employee + '/roles', 'PUT', {
      roleIds: [...roleIds, extraRole.body.id], reason,
    })).status).toBe(200);
    const additional = await apiAs(till, fresh, pos + '/sessions', 'POST', {
      registerId: backupRegister.body.id, openingFloat: 0,
    });
    expect(additional.status, JSON.stringify(additional.body)).toBe(200);
    const active = await apiAs(till, fresh, pos + '/sessions/active');
    expect(active.body).toMatchObject([
      { registerId: register.body.id, openingFloat: 10 },
      { registerId: backupRegister.body.id, openingFloat: 0 },
    ]);

    const countTill = await countContext.newPage();
    const countToken = await signIn(countTill, username, password);
    await countTill.goto('/vendor/pos/register');
    const closePanel = countTill.getByRole('region', { name: 'Shift closing' });
    const resume = countTill.getByRole('button', { name: 'Resume register ' + register.body.id, exact: true });
    await expect(resume.or(closePanel).first()).toBeVisible();
    if (await resume.isVisible()) await resume.click();
    const countDrawer = countTill.getByRole('region', { name: 'Cash drawer' });
    await expect(countDrawer.getByText('Expected drawer cash', { exact: true }).locator('+ dd')).toHaveText('20.55');
    const closePath = session + '/close';
    expect((await apiAs(countTill, countToken, closePath, 'POST', { requestId: randomUUID() })).status).toBe(400);
    expect((await apiAs(countTill, countToken, closePath, 'POST', {
      countedCash: 24, reason: ' ', requestId: randomUUID(),
    })).status).toBe(400);
    await closePanel.getByLabel('Counted drawer cash').fill('24.00');
    await closePanel.getByLabel(/Variance reason/).fill(reason);
    const closeResponse = countTill.waitForResponse(response => response.url().endsWith(session + '/close')
      && response.request().method() === 'POST');
    await closePanel.getByRole('button', { name: 'Reconcile and close session' }).click();
    const close = await closeResponse;
    expect(close.status(), await close.text()).toBe(200);
    const snapshot = await close.json();
    expect(snapshot).toMatchObject({ state: 'CLOSING', expectedCash: 20.55, countedCash: 24, variance: 3.45 });
    await expect(closePanel.locator('dd')).toHaveText(['20.55', '24.00', '3.45']);
    const replay = await apiAs(countTill, countToken, session + '/close', 'POST', close.request().postDataJSON());
    expect(replay.status).toBe(200);
    expect(replay.body).toEqual(snapshot);
    expect((await apiAs(countTill, countToken, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: 100,
    })).status).toBe(409);
    expect((await apiAs(countTill, countToken, session)).body).toMatchObject({ openingFloat: 10, state: 'CLOSING' });

    const reviewBody = { requestId: snapshot.requestId, reason: 'Recount requested' };
    expect((await apiAs(countTill, countToken, session + '/approve-variance', 'POST', reviewBody)).status).toBe(403);
    expect((await apiAs(page, admin, session + '/return-for-correction', 'POST', reviewBody)).status).toBe(404);
    const assignedReviewer = await apiAs(page, admin, managerRegisters, 'PUT', {
      registerIds: [...manager.registerIds, register.body.id], reason,
    });
    expect(assignedReviewer.status, JSON.stringify(assignedReviewer.body)).toBe(200);
    reviewRegisterAssigned = true;

    await page.goto('/vendor/pos/shift-review');
    await page.getByText('Supervisor shift review', { exact: true }).click();
    const loadReviews = page.getByRole('button', { name: 'Load pending shift reviews' });
    await loadReviews.click();
    const review = page.getByRole('region', { name: 'Review register ' + register.body.id, exact: true });
    const approve = review.getByRole('button', { name: /Approve variance/ });
    const returnCount = review.getByRole('button', { name: /Return register/ });
    await expect(returnCount).toBeDisabled();
    await review.getByLabel(/Supervisor reason/).fill(reviewBody.reason);
    const returnPath = session + '/return-for-correction';
    await page.route('**' + returnPath, async route => {
      const response = await route.fetch();
      await route.fulfill({ response, json: {} });
    }, { times: 1 });
    await returnCount.click();
    await expect(page.getByText(/Decision was not confirmed/)).toBeVisible();
    const retryDecision = page.waitForResponse(response => response.url().endsWith(returnPath));
    await page.getByRole('button', { name: 'Retry same review decision' }).click();
    const recorded = await retryDecision;
    expect(recorded.status(), await recorded.text()).toBe(200);
    expect(await recorded.json()).toMatchObject({
      close_request_id: snapshot.requestId, decision: 'RETURN_FOR_CORRECTION',
      reviewer: manager.username, reason: reviewBody.reason, counted_cash: 24,
    });
    await expect(page.getByText(/Supervisor decision recorded/)).toBeVisible();

    await closePanel.getByRole('button', { name: 'Refresh close status' }).click();
    await expect(closePanel.getByText(/Supervisor requested correction: Recount requested/)).toBeVisible();
    const returned = await apiAs(countTill, countToken, closePath, 'POST', close.request().postDataJSON());
    expect(returned.body).toMatchObject({ state: 'OPEN', reviewReason: reviewBody.reason });
    await closePanel.getByLabel('Counted drawer cash').fill('0');
    await closePanel.getByLabel(/Variance reason/).fill('Verified empty drawer');
    await closePanel.getByRole('button', { name: 'Reconcile and close session' }).click();
    await expect(closePanel.locator('dd')).toHaveText(['20.55', '0.00', '-20.55']);
    const corrected = await apiAs(countTill, countToken, session + '/close-status');
    expect(corrected.body.requestId).not.toBe(snapshot.requestId);
    expect((await apiAs(page, admin, session + '/approve-variance', 'POST', reviewBody)).status).toBe(409);
    await loadReviews.click();
    await expect(review.getByText(/Counted 0.00/)).toBeVisible();
    await review.getByLabel(/Supervisor reason/).fill('Recount verified independently');
    await approve.click();
    await expect(page.getByText(/Supervisor decision recorded/)).toBeVisible();
    await closePanel.getByRole('button', { name: 'Refresh close status' }).click();
    await expect(closePanel.getByText(/Approved by .*Recount verified independently/)).toBeVisible();
    const approved = await apiAs(countTill, countToken, session + '/close-status');
    expect(approved.body).toMatchObject({ state: 'CLOSED', countedCash: 0, variance: -20.55, reviewedBy: manager.username });
    expect((await apiAs(countTill, countToken, closePath, 'POST', {
      countedCash: '20.55', requestId: randomUUID(),
    })).status).toBe(409);
    expect((await apiAs(countTill, countToken, movementPath, 'POST', {
      type: 'CASH_IN', amount: '1', reason,
    }, randomUUID())).status).toBe(409);
    expect((await apiAs(countTill, countToken, pos + '/sales', 'POST', sale, randomUUID())).status).toBe(409);
    expect((await apiAs(countTill, countToken, session + '/close-status')).body).toEqual(approved.body);

    await countTill.getByRole('button', { name: 'Choose another session' }).click();
    await countTill.getByRole('button', { name: 'Resume register ' + backupRegister.body.id, exact: true }).click();
    await closePanel.getByLabel('Counted drawer cash').fill('0');
    await closePanel.getByRole('button', { name: 'Reconcile and close session' }).click();
    await expect(closePanel.getByText('Session closed.', { exact: true })).toBeVisible();
    await expect(closePanel.locator('dd')).toHaveText(['0.00', '0.00', '0.00']);
    const closed = await apiAs(countTill, countToken, pos + '/sessions/' + additional.body.id + '/close-status');
    expect(closed.body).toMatchObject({ state: 'CLOSED', expectedCash: 0, countedCash: 0, variance: 0 });

    const reopenPath = session + '/reopen';
    const reopenBody = { openingFloat: '7.25', reason: 'Supervisor inspected the drawer', requestId: randomUUID() };
    expect((await apiAs(countTill, countToken, reopenPath, 'POST', reopenBody)).status).toBe(403);
    await countTill.goto('/vendor/pos/drawer-records');
    await expect(countTill.getByRole('heading', { name: 'My closed shifts' })).toBeVisible();
    await expect(countTill.getByRole('form', { name: 'Supervisor shift reopening' })).toHaveCount(0);
    const receiptPath = pos + '/receipts/' + receipt.body.id + '/reprint';
    expect((await apiAs(countTill, countToken, receiptPath, 'POST', { reason: 'Requested copy' })).status).toBe(403);
    const copy = await apiAs(page, admin, receiptPath, 'POST', { reason: 'Requested copy' });
    expect(copy.status, JSON.stringify(copy.body)).toBe(200);
    expect(copy.body).toMatchObject({ id: receipt.body.id, receipt_number: receipt.body.receipt_number, copy: true });

    const drawerReviewPath = session + '/drawer-review';
    expect((await apiAs(countTill, countToken, drawerReviewPath)).status).toBe(403);
    expect((await apiAs(page, admin, session + '/reconciliation')).status).toBe(404);

    const outsider = await browser.newContext();
    try {
      const foreignPage = await outsider.newPage();
      const foreign = await signIn(foreignPage, demo.vendorBAdmin.username, demo.vendorBAdmin.password);
      for (const suffix of ['', '/reconciliation', '/drawer-review']) {
        const denied = await apiAs(foreignPage, foreign, session + suffix);
        expect(denied.status).toBe(404);
        expect(JSON.stringify(denied.body)).not.toContain(username);
      }
    } finally {
      await outsider.close();
    }

    await page.goto('/vendor/pos/drawer-records');
    const managerDrawer = page.getByRole('form', { name: 'Supervisor drawer review' });
    await managerDrawer.getByLabel('Shift reference for drawer review').fill(sessionId);
    await managerDrawer.getByRole('button', { name: 'Load cashier drawer' }).click();
    await expect(managerDrawer.getByRole('status')).toContainText(username);
    await expect(managerDrawer.locator('dd')).toHaveText(['10.00', '20.55', '0.00', '-20.55']);
    const reopen = page.getByRole('form', { name: 'Supervisor shift reopening' });
    await reopen.getByLabel('Previous closed shift reference').fill(sessionId);
    await reopen.getByLabel('New opening float').fill(reopenBody.openingFloat);
    await reopen.getByLabel('Supervisor reopening reason').fill(reopenBody.reason);
    await page.route('**' + reopenPath, async route => {
      const response = await route.fetch();
      await route.fulfill({ response, json: {} });
    }, { times: 1 });
    await reopen.getByRole('button', { name: 'Reopen register as a new shift' }).click();
    await expect(reopen.getByRole('alert')).toHaveText('Reopen outcome is uncertain. Retry the saved request.');
    await page.reload();
    const reopenedResponse = page.waitForResponse(response => response.url().endsWith(reopenPath));
    await reopen.getByRole('button', { name: 'Retry same reopen request' }).click();
    const reopenResult = await reopenedResponse;
    expect(reopenResult.status(), await reopenResult.text()).toBe(200);
    const successor = await reopenResult.json();
    expect(successor.previousSessionId).toBe(sessionId);
    expect(successor.id).not.toBe(sessionId);
    await expect(reopen.getByRole('status')).toContainText(successor.id);
    const successorPath = pos + '/sessions/' + successor.id;
    const newShift = await apiAs(page, admin, successorPath);
    expect(newShift.status).toBe(200);
    expect(newShift.body).toMatchObject({ registerId: register.body.id, openingFloat: 7.25, state: 'OPEN' });
    expect((await apiAs(countTill, countToken, successorPath)).status).toBe(404);
    expect((await apiAs(countTill, countToken, session + '/close-status')).body).toEqual(approved.body);
    expect((await apiAs(page, admin, successorPath + '/close', 'POST', {
      countedCash: '7.25', requestId: randomUUID(),
    })).status).toBe(200);
    const reopenCommand = reopenResult.request().postDataJSON();
    expect((await apiAs(page, admin, reopenPath, 'POST', reopenCommand)).body).toEqual(successor);
    expect((await apiAs(page, admin, successorPath)).body.state).toBe('CLOSED');
    expect((await apiAs(page, admin, reopenPath, 'POST', { ...reopenCommand, openingFloat: '1' })).status).toBe(409);

    const ownerRevoked = await apiAs(page, admin, employee + '/registers', 'PUT', {
      registerIds: [backupRegister.body.id], reason,
    });
    expect(ownerRevoked.status).toBe(200);
    expect((await apiAs(countTill, countToken, session + '/reconciliation')).status).toBe(404);
    expect((await apiAs(page, admin, drawerReviewPath)).status).toBe(404);
    expect((await apiAs(page, admin, employee + '/registers', 'PUT', { registerIds, reason })).status).toBe(200);

    await managerDrawer.getByLabel('Shift reference for drawer review').fill(sessionId);
    await managerDrawer.getByRole('button', { name: 'Load cashier drawer' }).click();
    await expect(managerDrawer.getByRole('status')).toContainText(username);
    expect((await apiAs(page, admin, managerRegisters, 'PUT', { registerIds: manager.registerIds, reason })).status).toBe(200);
    reviewRegisterAssigned = false;
    await managerDrawer.getByRole('button', { name: 'Load cashier drawer' }).click();
    await expect(managerDrawer.getByRole('alert')).toContainText('Drawer unavailable');
    await expect(managerDrawer.getByRole('status')).toHaveCount(0);
  } finally {
    await countContext.close();
    await context.close();
    if (reviewRegisterAssigned) {
      expect((await apiAs(page, admin, managerRegisters, 'PUT', { registerIds: manager.registerIds, reason })).status).toBe(200);
    }
    if (!disabled) {
      expect((await apiAs(page, admin, employee + '/disable', 'POST', { reason })).status).toBe(200);
    }
  }
});
