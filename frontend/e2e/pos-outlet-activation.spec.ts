import { randomUUID } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const reason = 'POS-007 first outlet and cashier assignment acceptance';

async function activate(page: Page, token: string, username: string) {
  const password = 'Pos-007-Fixture-' + randomUUID();
  await page.goto('/vendor/invitation');
  await page.getByLabel('Invitation token').fill(token);
  await page.getByLabel('New password').fill(password);
  await page.getByLabel('Confirm password').fill(password);
  await page.getByRole('button', { name: 'Activate account' }).click();
  await expect(page.getByText(/Your account is activated/)).toBeVisible();
  await page.goto('/vendor/pos');
  return signIn(page, username, password);
}

test('POS-007 and POS-026 activate an outlet and issue its first numbered receipts', async ({ page, browser }) => {
  test.setTimeout(150_000);
  const platform = await signIn(page, demo.platformAdmin.username, demo.platformAdmin.password);
  const suffix = randomUUID().slice(0, 8);
  const adminUsername = 'pos007-admin-' + suffix + '@example.test';
  const cashierUsername = 'pos007-cashier-' + suffix + '@example.test';
  const onboarded = await apiAs(page, platform, '/api/v1/platform/tenants', 'POST', {
    slug: 'pos007-' + suffix, name: 'POS acceptance ' + suffix, legalName: 'Test vendor ' + suffix,
    initialVendorAdminUsername: adminUsername, termsAccepted: true,
  });
  expect(onboarded.status).toBe(201);
  const { tenant, initialBranchId: branch, invitationToken } = onboarded.body;
  expect(branch).toBeGreaterThan(0);
  for (const status of ['UNDER_REVIEW', 'ACTIVE']) {
    const transitioned = await apiAs(page, platform, '/api/v1/platform/tenants/' + tenant.id + '/lifecycle',
      'POST', { status, reason });
    expect(transitioned.status, JSON.stringify(transitioned.body)).toBe(200);
  }
  const plan = await apiAs(page, platform, '/api/v1/platform/subscription-plans', 'POST', {
    planKey: 'pos007-' + suffix, displayName: 'POS acceptance trial', price: 0, currency: 'INR',
    billingInterval: 'MONTHLY', maxUsers: 3, maxStorageMb: 256, maxBranches: 1, maxWarehouses: 0,
    entitlements: JSON.stringify({ features: { POS: true, CATALOG: true, INVENTORY: true, ADMINISTRATION: true, ORDERS: true } }),
    trialEligible: true, graceDays: 0, taxMetadata: '{}', invoiceDescription: reason,
  });
  expect(plan.status, JSON.stringify(plan.body)).toBe(201);
  const subscription = await apiAs(page, platform, '/api/v1/platform/tenants/' + tenant.id + '/subscription', 'POST', {
    planId: plan.body.id, expectedPlanVersion: plan.body.currentVersion,
    periodStart: new Date().toISOString().slice(0, 10), usePlanInterval: true, reason,
  });
  expect(subscription.status, JSON.stringify(subscription.body)).toBe(200);
  expect(subscription.body.status).toBe("ACTIVE");

  const adminContext = await browser.newContext();
  const cashierContext = await browser.newContext();
  try {
    const adminPage = await adminContext.newPage();
    const admin = await activate(adminPage, invitationToken, adminUsername);
    const adminEmployees = await apiAs(adminPage, admin, '/api/v1/vendor/employees');
    expect(adminEmployees.status).toBe(200);
    expect(adminEmployees.body).toContainEqual(expect.objectContaining({ username: adminUsername, branchId: branch, registerIds: [] }));
    const settings = await apiAs(adminPage, admin, pos + '/settings');
    expect(settings.status).toBe(200);
    expect(settings.body).toMatchObject({ branch, name: 'Main Branch' });

    const register = await apiAs(adminPage, admin, pos + '/registers', 'POST', { reason });
    expect(register.status, JSON.stringify(register.body)).toBe(200);
    const till: number = register.body.id;
    const role = await apiAs(adminPage, admin, '/api/v1/vendor/roles', 'POST', {
      roleKey: 'pos007-cashier', displayName: 'Assigned POS cashier',
      permissions: ['POS_VIEW', 'POS_SESSION_OPEN', 'POS_SESSION_CLOSE', 'POS_SALE_CREATE',
        'POS_TENDER_CASH_RECORD', 'POS_RECEIPT_VIEW'], reason,
    });
    expect(role.status, JSON.stringify(role.body)).toBe(201);
    const invitation = await apiAs(adminPage, admin, '/api/v1/vendor/employees', 'POST', {
      username: cashierUsername, roleId: role.body.id, branchId: branch, reason,
    });
    expect(invitation.status).toBe(201);

    const cashierPage = await cashierContext.newPage();
    const cashier = await activate(cashierPage, invitation.body.invitationToken, cashierUsername);
    const picker = cashierPage.getByRole('button', { name: 'Load assigned registers' });
    const open = cashierPage.getByRole('button', { name: 'Open session', exact: true });
    await picker.click();
    await expect(cashierPage.getByRole('alert')).toContainText('No active register is assigned to you at this outlet');
    await expect(open).toBeDisabled();
    const unassigned = await apiAs(cashierPage, cashier, pos + '/sessions', 'POST', { registerId: till, openingFloat: 0 });
    expect(unassigned.status).toBe(404);
    const assignment = '/api/v1/vendor/employees/' + encodeURIComponent(cashierUsername) + '/registers';
    // Register 910011 is a seeded till in the independent Saumya tenant.
    const foreign = await apiAs(adminPage, admin, assignment, 'PUT', { registerIds: [910011], reason });
    expect(foreign.status).toBe(404);
    const granted = await apiAs(adminPage, admin, assignment, 'PUT', { registerIds: [till], reason });
    expect(granted.status).toBe(200);
    expect(granted.body).toMatchObject({ username: cashierUsername, branchId: branch, registerIds: [till] });

    const product = await createStockedProduct(adminPage, admin, 'POS007-' + suffix, 10, reason);
    await picker.click();
    const select = cashierPage.getByRole('combobox', { name: /^Assigned register/ });
    await expect(select.getByRole('option', { name: 'Register ' + till + ' · Available' })).toBeAttached();
    await expect(select.getByRole('option')).toHaveCount(2);
    await select.selectOption(String(till));
    await cashierPage.getByLabel('Opening float').fill('0');
    const opened = cashierPage.waitForResponse(response =>
      response.url().endsWith(pos + '/sessions') && response.request().method() === 'POST');
    await open.click();
    const openResponse = await opened;
    expect(openResponse.status(), await openResponse.text()).toBe(200);
    const session = (await openResponse.json()).id as string;

    const scanner = cashierPage.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
    await scanner.fill(product.sku);
    await scanner.press('Enter');
    await expect(cashierPage.getByText('Added ' + product.name, { exact: true })).toBeVisible();
    const workspaceToggle = cashierPage.getByRole('button', { name: 'Open workspace menu' });
    if (await workspaceToggle.isVisible().catch(() => false)) await workspaceToggle.click();
    const currentBill = cashierPage.getByRole('link', { name: 'Current Bill' });
    await expect(currentBill).toBeVisible();
    await currentBill.click();
    await cashierPage.getByLabel('Cash received', { exact: true }).fill('10');
    const sold = cashierPage.waitForResponse(response =>
      response.url().endsWith(pos + '/sales') && response.request().method() === 'POST');
    await cashierPage.getByRole('button', { name: 'Complete cash sale' }).click();
    const saleResponse = await sold;
    expect(saleResponse.status(), await saleResponse.text()).toBe(200);
    const firstReceipt = await saleResponse.json();
    expect(firstReceipt).toMatchObject({ branch_id: branch, receipt_number: 1, total: 10, tax_invoice: false, invoices: [],
      tenders: [{ method: 'CASH', appliedAmount: 10, collectedBy: cashierUsername }] });
    await expect(cashierPage.getByRole('heading', { name: 'Receipt ' + branch + '/1' })).toBeVisible();
    const scan = await apiAs(cashierPage, cashier, pos + '/catalogue/scan?code=' + product.sku);
    expect(scan.status).toBe(200);
    expect(scan.body.quantity).toBe(3);

    const sale = {
      sessionId: session, items: [{ productId: product.id, quantity: 1 }], cashReceived: '10',
    };
    const invoiceKey = randomUUID();
    const [invoiced, regular] = await Promise.all([
      apiAs(cashierPage, cashier, pos + '/sales', 'POST', { ...sale, invoiceRequested: true }, invoiceKey),
      apiAs(cashierPage, cashier, pos + '/sales', 'POST', { ...sale, invoiceRequested: false }, randomUUID()),
    ]);
    expect(invoiced.status, JSON.stringify(invoiced.body)).toBe(200);
    expect(regular.status, JSON.stringify(regular.body)).toBe(200);
    expect([invoiced.body.receipt_number, regular.body.receipt_number].sort((a, b) => a - b)).toEqual([2, 3]);
    expect(invoiced.body).toMatchObject({ branch_id: branch, tax_invoice: true,
      invoices: [{ invoice_number: 'INV-' + branch + '-' + invoiced.body.receipt_number, total: 10 }] });
    expect(regular.body).toMatchObject({ branch_id: branch, tax_invoice: false, invoices: [] });
    expect(new Set([firstReceipt.id, invoiced.body.id, regular.body.id]).size).toBe(3);
    const retry = await apiAs(cashierPage, cashier, pos + '/sales', 'POST', { ...sale, invoiceRequested: true }, invoiceKey);
    expect(retry.status).toBe(200);
    expect(retry.body).toEqual(invoiced.body);
    const recovered = await apiAs(cashierPage, cashier, pos + '/receipts/' + invoiced.body.id);
    expect(recovered.status).toBe(200);
    expect(recovered.body).toEqual(invoiced.body);
    const next = await apiAs(cashierPage, cashier, pos + '/sales', 'POST', { ...sale, invoiceRequested: false }, randomUUID());
    expect(next.status, JSON.stringify(next.body)).toBe(200);
    expect(next.body).toMatchObject({ branch_id: branch, receipt_number: 4, invoices: [] });

    const revoked = await apiAs(adminPage, admin, assignment, 'PUT', { registerIds: [], reason });
    expect(revoked.status).toBe(200);
    const denied = await apiAs(cashierPage, cashier, pos + '/catalogue/scan?code=' + product.sku);
    expect(denied.status).toBe(403);
    expect((await apiAs(cashierPage, cashier, pos + '/sessions/' + session + '/resume', 'POST', {})).status).toBe(404);
  } finally {
    await cashierContext.close();
    await adminContext.close();
  }
});
