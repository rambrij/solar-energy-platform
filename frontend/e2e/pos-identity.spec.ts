import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const vendor = '/api/v1/vendor';
const reason = 'POS-019 cashier attribution acceptance';

test('POS-019 attributes sales and drawer activity to an assigned individual cashier', async ({ page, browser }) => {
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
      'POS_RECEIPT_VIEW', 'POS_CASH_IN'],
  });
  expect(role.status, JSON.stringify(role.body)).toBe(201);
  const roleIds = [role.body.id];
  const created = await apiAs(page, admin, vendor + '/employees', 'POST', {
    username, branchId: manager.branchId, roleId: role.body.id, reason,
  });
  expect(created.status).toBe(201);
  const register = await apiAs(page, admin, pos + '/registers', 'POST', { reason });
  expect(register.status, JSON.stringify(register.body)).toBe(200);
  const registerIds = [register.body.id];
  const context = await browser.newContext();
  const till = await context.newPage();
  let disabled = false;
  try {
    await till.goto('/');
    const anonymousPost = async (path: string, data: unknown) => {
      const csrf = await till.request.get('/api/v1/auth/csrf');
      expect(csrf.ok()).toBe(true);
      return till.request.post(path, { data, headers: { 'X-XSRF-TOKEN': (await csrf.json()).token } });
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

    const opened = await apiAs(till, cashier, pos + '/sessions', 'POST', {
      registerId: register.body.id, openingFloat: 10,
    });
    expect(opened.status, JSON.stringify(opened.body)).toBe(200);
    const sessionId = opened.body.id;
    const session = pos + '/sessions/' + sessionId;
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
    const reconciliation = await apiAs(till, cashier, session + '/reconciliation');
    expect(reconciliation.status).toBe(200);
    expect(reconciliation.body).toMatchObject({ sessionId, cashApplied: 12, cashIn: 2.05, expectedCash: 24.05,
      movements: [{ cashier: username, amount: 2.05 }] });

    await till.goto('/vendor/pos');
    await till.getByRole('button', { name: 'Resume register ' + register.body.id, exact: true }).click();
    await expect(till.getByText('Cashier ' + username, { exact: true })).toBeVisible();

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
  } finally {
    await context.close();
    if (!disabled) {
      expect((await apiAs(page, admin, employee + '/disable', 'POST', { reason })).status).toBe(200);
    }
  }
});
