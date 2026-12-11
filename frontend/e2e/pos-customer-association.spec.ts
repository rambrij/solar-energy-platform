import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const association = '/api/v1/customer/pos-association';
const reason = 'Walk-in account association acceptance';

test('POS-003 requires customer sign-in and consent and rejects links for cancelled sales', async ({ page, browser }) => {
  test.setTimeout(90_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const product = await createStockedProduct(page, admin, 'E2E-ASSOC-' + randomUUID().slice(0, 8), 10, reason);

  const cashierContext = await browser.newContext();
  const customerContext = await browser.newContext();
  const otherCustomerContext = await browser.newContext();
  try {
    const cashierPage = await cashierContext.newPage();
    const cashier = await signIn(cashierPage, demo.cashier.username, demo.cashier.password);
    const registers = await apiAs(cashierPage, cashier, pos + '/registers?page=0&size=12');
    const active = await apiAs(cashierPage, cashier, pos + '/sessions/active');
    expect(registers.status).toBe(200);
    expect(active.status).toBe(200);
    const registerId = active.body.find((row: { state: string }) => row.state === 'OPEN')?.registerId ??
      registers.body.items.find((row: { available: boolean }) => row.available)?.id;
    expect(registerId).toBeTruthy();
    const sessionId = await openOrResume(cashierPage, cashier, registerId);
    const reserve = async (ownerPage = cashierPage, owner = cashier, session = sessionId) => {
      const draft = await apiAs(ownerPage, owner, pos + '/drafts', 'POST', {
        sessionId: session, items: [{ productId: product.id, quantity: 1 }],
      }, randomUUID());
      expect(draft.status, JSON.stringify(draft.body)).toBe(200);
      return draft.body.id as string;
    };

    const orderId = await reserve();
    await cashierPage.goto('/vendor/pos');
    await cashierPage.getByRole('button', { name: /^Resume register/ }).click();
    await cashierPage.getByRole('link', { name: 'Held Bills' }).click();
    const draft = cashierPage.getByRole('region', { name: 'Draft ' + orderId });
    const createLink = draft.getByRole('button', { name: 'Create customer approval link' });
    await expect(createLink).toBeDisabled();
    await draft.getByLabel('Customer requested linking their own account').check();
    await createLink.click();
    const link = draft.getByRole('link', { name: 'Customer approval link' });
    await expect(link).toBeVisible();
    const approvalUrl = (await link.getAttribute('href'))!;
    const code = new URL(approvalUrl).hash.slice(1);

    expect((await apiAs(cashierPage, cashier, association + '/preview', 'POST', { token: code })).status).toBe(403);

    const customerPage = await customerContext.newPage();
    await customerPage.goto(approvalUrl);
    await expect(customerPage.getByRole('form', { name: 'Sign in', exact: true })).toBeVisible();
    await expect(customerPage.getByRole('button', { name: 'Review purchase' })).toHaveCount(0);
    const customer = await signIn(customerPage, demo.secondCustomer.username, demo.secondCustomer.password);
    await expect(customerPage.getByLabel('Customer approval code')).toHaveValue(code);
    await customerPage.getByRole('button', { name: 'Review purchase' }).click();
    const approve = customerPage.getByRole('button', { name: 'Approve account association' });
    await expect(approve).toBeDisabled();
    expect((await apiAs(customerPage, customer, association + '/approve', 'POST',
      { token: code, consent: false })).status).toBe(400);
    await customerPage.getByRole('checkbox', { name: /I consent to linking/ }).check();
    await approve.click();
    await expect(customerPage.getByText(/Purchase linked to your account/)).toBeVisible();

    const paid = await apiAs(cashierPage, cashier, pos + '/drafts/' + orderId + '/finalize-cash',
      'POST', { cashReceived: 10 });
    expect(paid.status, JSON.stringify(paid.body)).toBe(200);
    const replay = await apiAs(customerPage, customer, association + '/approve', 'POST', { token: code, consent: true });
    expect(replay.status).toBe(200);
    expect(replay.body).toEqual({ vendorName: expect.any(String), total: 10, status: 'ASSOCIATED' });
    const order = await apiAs(customerPage, customer, '/api/v1/customer/orders/' + orderId);
    expect(order.status, JSON.stringify(order.body)).toBe(200);

    const otherCustomerPage = await otherCustomerContext.newPage();
    const otherCustomer = await signIn(otherCustomerPage, demo.customer.username, demo.customer.password);
    expect((await apiAs(otherCustomerPage, otherCustomer, association + '/preview',
      'POST', { token: code })).status).toBe(404);
    expect((await apiAs(otherCustomerPage, otherCustomer, '/api/v1/customer/orders/' + orderId)).status).toBe(404);

    const employees = await apiAs(page, admin, '/api/v1/vendor/employees');
    expect(employees.status).toBe(200);
    const adminRegister = employees.body.find((row: { username: string }) =>
      row.username === demo.vendorAdmin.username)?.registerIds[0];
    expect(adminRegister).toBeTruthy();
    const adminSession = await openOrResume(page, admin, adminRegister);
    const cancelledId = await reserve(page, admin, adminSession);
    const pending = await apiAs(page, admin, pos + '/sales/' + cancelledId + '/customer-association',
      'POST', { customerRequested: true });
    expect(pending.status).toBe(200);
    const cancelled = await apiAs(page, admin, pos + '/drafts/' + cancelledId + '/cancel', 'POST', { reason });
    expect(cancelled.status, JSON.stringify(cancelled.body)).toBe(200);
    await customerPage.reload();
    await customerPage.getByLabel('Customer approval code').fill(pending.body.token);
    const rejected = customerPage.waitForResponse(response => response.url().endsWith(association + '/preview'));
    await customerPage.getByRole('button', { name: 'Review purchase' }).click();
    expect((await rejected).status()).toBe(404);
    await expect(customerPage.getByRole('alert')).toContainText('Approval unavailable');
    await expect(approve).toHaveCount(0);
  } finally {
    await cashierContext.close();
    await customerContext.close();
    await otherCustomerContext.close();
  }
});
