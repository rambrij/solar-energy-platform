import { randomUUID } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume, openWorkspaceLink } from './pos-fixtures';

const pos = '/api/v1/vendor/pos';
const storefront = '/api/v1/marketplace/vendors/saumya-rooftops';
const drafts = '/api/v1/customer/checkout/drafts';
const reason = 'POS-006 shared catalogue acceptance';

async function openAdminRegister(page: Page, token: string, username: string): Promise<number> {
  const employees = await apiAs(page, token, '/api/v1/vendor/employees');
  expect(employees.status).toBe(200);
  const registerId = employees.body.find((row: { username: string }) => row.username === username)?.registerIds[0];
  expect(registerId).toBeTruthy();
  await openOrResume(page, token, registerId);
  return registerId;
}

test('POS-006, POS-008, POS-009, POS-018 and POS-032 preserve shared pricing, order scope, snapshots and channel reports', async ({ page, browser, request }) => {
  test.setTimeout(150_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const suffix = randomUUID().slice(0, 8);
  const description = 'Monocrystalline panel with a black frame.';
  const revisedDescription = 'Updated panel specification.';
  const product = await createStockedProduct(page, admin, 'POS006-' + suffix, 7.49, reason, { taxRate: 9.2, description });
  const promotion = await apiAs(page, admin, '/api/v1/vendor/catalog/products/' + product.id + '/promotion', 'PUT',
    { percent: 50, reason });
  expect(promotion.status, JSON.stringify(promotion.body)).toBe(200);
  expect(promotion.body).toEqual({ listPrice: 7.49, price: 3.75, percent: 50 });
  const query = '?q=' + encodeURIComponent(product.sku);
  const scanPath = pos + '/catalogue/scan?code=' + encodeURIComponent(product.sku);
  const detailPath = storefront + '/products/' + product.id;
  const posProjection = { id: product.id, price: 3.75, list_price: 7.49, discount_percent: 50, tax_rate: 9.2 };
  const publicProjection = { id: product.id, price: 3.75, listPrice: 7.49, discountPercent: 50, taxRate: 9.2 };

  const registerId = await openAdminRegister(page, admin, demo.vendorAdmin.username);
  const searchPos = await apiAs(page, admin, pos + '/catalogue' + query);
  expect(searchPos.status).toBe(200);
  expect(searchPos.body.items).toMatchObject([posProjection]);
  const scan = await apiAs(page, admin, scanPath);
  expect(scan.status).toBe(200);
  expect(scan.body).toMatchObject(posProjection);
  const searchOnline = await request.get(storefront + '/catalogue' + query);
  expect(searchOnline.ok()).toBeTruthy();
  expect((await searchOnline.json()).items).toMatchObject([publicProjection]);
  const detail = await request.get(detailPath);
  expect(detail.ok()).toBeTruthy();
  expect(await detail.json()).toMatchObject({
    id: product.id, unitPrice: 3.75, listPrice: 7.49, discountPercent: 50, taxRate: 9.2, unitTax: 0.35, unitTotal: 4.10,
  });

  const current = await apiAs(page, admin, pos + '/sessions/active');
  expect(current.status).toBe(200);
  const adminSession = current.body.find((row: { registerId: number }) => row.registerId === registerId);
  expect(adminSession).toBeTruthy();
  const combinedReportPath = pos + '/reports/sales?channel=ALL';
  const beforePosReport = await apiAs(page, admin, combinedReportPath);
  expect(beforePosReport.status).toBe(200);
  const priorStoreTotals = beforePosReport.body.channels.find((row: { channel: string }) => row.channel === 'IN_STORE').totals;
  const priorCashTender = beforePosReport.body.tenderTotals.find((row: { method: string }) => row.method === 'CASH');
  const forged = await apiAs(page, admin, pos + '/sales', 'POST', {
    sessionId: adminSession.id, items: [{ productId: product.id, quantity: 1 }], cashReceived: 5,
    tenantId: 920001, branchId: 920001, cashier: demo.cashier.username, customerId: 949012,
  }, randomUUID());
  expect(forged.status, JSON.stringify(forged.body)).toBe(400);
  const cashierContext = await browser.newContext();
  try {
    const cashierPage = await cashierContext.newPage();
    const cashier = await signIn(cashierPage, demo.cashier.username, demo.cashier.password);
    const borrowed = await apiAs(cashierPage, cashier, pos + '/sales', 'POST', {
      sessionId: adminSession.id, items: [{ productId: product.id, quantity: 1 }], cashReceived: 5,
    }, randomUUID());
    expect(borrowed.status, JSON.stringify(borrowed.body)).toBe(404);
  } finally {
    await cashierContext.close();
  }

  await page.goto('/vendor/pos');
  await page.getByRole('button', { name: 'Resume register ' + registerId, exact: true }).click();
  const scanner = page.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
  await scanner.fill(product.sku);
  await scanner.press('Enter');
  await expect(page.getByText('Added ' + product.name, { exact: true })).toBeVisible();
  await openWorkspaceLink(page, 'Current Bill');
  await page.getByLabel('Include buyer details supplied for this sale').check();
  await page.getByLabel('Buyer contact (optional)', { exact: true }).fill(demo.secondCustomer.username);
  await page.getByLabel('Cash received', { exact: true }).fill('5');
  const posSale = page.waitForResponse(response => response.url().endsWith(pos + '/sales') &&
    response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Complete cash sale' }).click();
  const posResponse = await posSale;
  expect(posResponse.status(), await posResponse.text()).toBe(200);
  const paidPos = await posResponse.json();
  expect(paidPos).toMatchObject({ customer_id: null, sales_channel: 'IN_STORE', total: 4.10, items: [{ name: product.name, description, price: 3.75, list_price: 7.49,
    discount: 3.74, tax_rate: 9.2, tax: 0.35, total: 4.10 }] });
  const afterPosReport = await apiAs(page, admin, combinedReportPath);
  expect(afterPosReport.status).toBe(200);
  expect(afterPosReport.body.totals).toMatchObject({
    paidOrders: beforePosReport.body.totals.paidOrders + 1,
    sales: Math.round((beforePosReport.body.totals.sales + 4.10) * 100) / 100,
    tax: Math.round((beforePosReport.body.totals.tax + 0.35) * 100) / 100,
    beforeTax: Math.round((beforePosReport.body.totals.beforeTax + 3.75) * 100) / 100,
    cashReceived: Math.round((beforePosReport.body.totals.cashReceived + 5.00) * 100) / 100,
    changeGiven: Math.round((beforePosReport.body.totals.changeGiven + 0.90) * 100) / 100,
    cashApplied: Math.round((beforePosReport.body.totals.cashApplied + 4.10) * 100) / 100,
    units: beforePosReport.body.totals.units + 1,
  });
  const storeAfterPos = afterPosReport.body.channels.find((row: { channel: string }) => row.channel === 'IN_STORE').totals;
  expect(storeAfterPos.paidOrders).toBe(priorStoreTotals.paidOrders + 1);
  expect(storeAfterPos.sales).toBe(Math.round((priorStoreTotals.sales + 4.10) * 100) / 100);
  const cashAfterPos = afterPosReport.body.tenderTotals.find((row: { method: string }) => row.method === 'CASH');
  expect(cashAfterPos).toMatchObject({
    tenders: (priorCashTender?.tenders ?? 0) + 1,
    appliedAmount: Math.round(((priorCashTender?.appliedAmount ?? 0) + 4.10) * 100) / 100,
  });
  expect(afterPosReport.body.totals.sales).toBe(Math.round(afterPosReport.body.channels.reduce((sum: number, row: { totals: { sales: number } }) => sum + row.totals.sales, 0) * 100) / 100);

  await expect(page.getByRole('region', { name: 'Sale receipt' }).getByText(description, { exact: true })).toBeVisible();
  const inStoreOrder = await apiAs(page, admin, pos + '/orders/' + paidPos.id);
  expect(inStoreOrder.status).toBe(200);
  expect(inStoreOrder.body.order).toMatchObject({ id: paidPos.id, channel: 'IN_STORE', status: 'PAID' });
  expect(inStoreOrder.body.items).toMatchObject([{ description, productId: product.id, unitPrice: 3.75,
    tax: 0.35, discount: 3.74, total: 4.10 }]);
  expect((await request.get(drafts)).status()).toBe(401);

  const foreignContext = await browser.newContext();
  try {
    const foreignPage = await foreignContext.newPage();
    const foreignAdmin = await signIn(foreignPage, demo.vendorBAdmin.username, demo.vendorBAdmin.password);
    const foreignProduct = await createStockedProduct(foreignPage, foreignAdmin, 'HELIO-' + product.sku, 99, reason);
    await openAdminRegister(foreignPage, foreignAdmin, demo.vendorBAdmin.username);
    const foreignSearch = await apiAs(foreignPage, foreignAdmin, pos + '/catalogue' + query);
    expect(foreignSearch.status, JSON.stringify(foreignSearch.body)).toBe(200);
    expect(foreignSearch.body.items).toMatchObject([{ id: foreignProduct.id, price: 99 }]);
    expect((await apiAs(foreignPage, foreignAdmin, scanPath)).status).toBe(404);
    const foreignLine = await apiAs(page, admin, pos + '/sales', 'POST', {
      sessionId: adminSession.id, items: [{ productId: foreignProduct.id, quantity: 1 }], cashReceived: 100,
    }, randomUUID());
    expect(foreignLine.status).toBe(404);
    expect((await apiAs(foreignPage, foreignAdmin, pos + '/orders/' + paidPos.id)).status).toBe(404);
    expect((await request.get(storefront + '/products/' + foreignProduct.id)).status()).toBe(404);
    expect((await request.get('/api/v1/marketplace/vendors/helio-rural/catalogue' + query)).status()).toBe(404);
  } finally {
    await foreignContext.close();
  }

  const customerContext = await browser.newContext();
  const customerPage = await customerContext.newPage();
  let draftId: string | undefined;
  let customer: string | undefined;
  try {
    customer = await signIn(customerPage, demo.secondCustomer.username, demo.secondCustomer.password);
    await customerPage.goto('/vendors/saumya-rooftops/products');
    // Customer sign-in and cookie refresh can both publish a fresh actor snapshot
    // during route mount. Wait for that boot sequence before entering controlled input.
    await customerPage.waitForLoadState('networkidle');
    const customerCatalogue = customerPage.getByRole('region', { name: 'Vendor products' });
    await expect(customerCatalogue).toHaveAttribute('aria-busy', 'false');
    const search = customerPage.getByLabel('Search products', { exact: true });
    const filteredCatalogueResponse = customerPage.waitForResponse(response => {
      const url = new URL(response.url());
      return url.pathname === '/api/v1/marketplace/vendors/saumya-rooftops/catalogue'
        && url.searchParams.get('q') === product.sku
        && response.request().method() === 'GET';
    });
    await search.fill(product.sku);
    await expect(search).toHaveValue(product.sku);
    const filteredCatalogue = await filteredCatalogueResponse;
    expect(filteredCatalogue.status()).toBe(200);
    const filteredBody = await filteredCatalogue.json();
    expect(filteredBody.items).toEqual(expect.arrayContaining([
      expect.objectContaining({ id: product.id, discountPercent: 50 }),
    ]));
    const card = customerPage.locator('li.product-card').filter({ hasText: product.name });
    await expect(card.getByText('50% approved offer')).toBeVisible();
    const cartAdded = customerPage.waitForResponse(response => response.url().endsWith('/api/v1/customer/cart/items') &&
      response.request().method() === 'POST');
    await card.getByRole('button', { name: 'Buy Now' }).click();
    const cartResponse = await cartAdded;
    expect(cartResponse.status(), await cartResponse.text()).toBe(200);
    const cartLine = { productId: product.id, quantity: 1, unitPrice: 3.75, listPrice: 7.49,
      discount: 3.74, taxRate: 9.2, tax: 0.35, total: 4.10 };
    expect(await cartResponse.json()).toMatchObject({ items: [cartLine], total: 4.10 });

    const reserved = customerPage.getByRole('region', { name: 'Reserved online drafts' });
    await reserved.getByLabel('Delivery address').fill('12 Solar Park\n411001');
    const draftCreated = customerPage.waitForResponse(response => response.url().endsWith(drafts) &&
      response.request().method() === 'POST');
    await reserved.getByRole('button', { name: 'Continue to payment' }).click();
    const draftResponse = await draftCreated;
    expect(draftResponse.status(), await draftResponse.text()).toBe(200);
    const draft = await draftResponse.json();
    draftId = draft.id;
    expect(draft).toMatchObject({ items: [cartLine], total: 4.10 });
    await expect(reserved.getByText(/System simulation/)).toBeVisible();
    const drawerPath = pos + '/sessions/' + adminSession.id + '/reconciliation';
    const onlineReportPath = pos + '/reports/sales?channel=ONLINE';
    const beforeCombinedOnline = await apiAs(page, admin, combinedReportPath);
    expect(beforeCombinedOnline.status).toBe(200);
    const beforeOnline = await apiAs(page, admin, onlineReportPath);
    expect(beforeOnline.status).toBe(200);
    const priorGateway = beforeOnline.body.tenderTotals.find((row: {method: string}) => row.method === 'ONLINE_GATEWAY');
    const drawerBefore = await apiAs(page, admin, drawerPath);
    expect(drawerBefore.status).toBe(200);
    const paymentPath = drafts + '/' + draft.id + '/payment';
    const injectedMerchant = await apiAs(customerPage, customer, paymentPath, 'POST',
      { method: 'UPI', merchantAccount: 'mock-vendor-920001', tenantId: 920001 });
    expect(injectedMerchant.status).toBe(400);
    const untouched = await apiAs(customerPage, customer, paymentPath);
    expect(untouched.status).toBe(200);
    expect(untouched.body).toMatchObject({ state: 'NOT_STARTED', merchantAccount: null });
    const started = customerPage.waitForResponse(response =>
      response.url().endsWith(paymentPath) && response.request().method() === 'POST');
    await reserved.getByRole('button', { name: 'Pay with UPI' }).click();
    const paymentResponse = await started;
    expect(paymentResponse.status(), await paymentResponse.text()).toBe(200);
    expect(await paymentResponse.json()).toMatchObject({ orderId: draft.id, state: 'PENDING',
      paymentMode: 'MOCK', merchantAccount: null, checkoutUrl: null });
    await expect(customerPage.getByRole('region', { name: 'Order confirmation' })).toContainText(draft.id);
    draftId = undefined;
    const drawerAfter = await apiAs(page, admin, drawerPath);
    expect(drawerAfter).toEqual(drawerBefore);
    const onlineReport = await apiAs(page, admin, onlineReportPath);
    expect(onlineReport.status).toBe(200);
    expect(onlineReport.body.tenderTotals).toEqual([{
      method: 'ONLINE_GATEWAY', tenders: (priorGateway?.tenders ?? 0) + 1,
      appliedAmount: Math.round((priorGateway?.appliedAmount ?? 0) * 100 + 410) / 100,
    }]);
    const afterCombinedOnline = await apiAs(page, admin, combinedReportPath);
    expect(afterCombinedOnline.status).toBe(200);
    expect(afterCombinedOnline.body.totals).toMatchObject({
      paidOrders: beforeCombinedOnline.body.totals.paidOrders + 1,
      sales: Math.round((beforeCombinedOnline.body.totals.sales + 4.10) * 100) / 100,
      tax: Math.round((beforeCombinedOnline.body.totals.tax + 0.35) * 100) / 100,
      beforeTax: Math.round((beforeCombinedOnline.body.totals.beforeTax + 3.75) * 100) / 100,
      cashReceived: beforeCombinedOnline.body.totals.cashReceived,
      changeGiven: beforeCombinedOnline.body.totals.changeGiven,
      cashApplied: beforeCombinedOnline.body.totals.cashApplied,
    });
    const beforeOnlineChannel = beforeCombinedOnline.body.channels.find((row: { channel: string }) => row.channel === 'ONLINE').totals;
    const afterOnlineChannel = afterCombinedOnline.body.channels.find((row: { channel: string }) => row.channel === 'ONLINE').totals;
    const afterCombinedStore = afterCombinedOnline.body.channels.find((row: { channel: string }) => row.channel === 'IN_STORE').totals;
    expect(afterOnlineChannel.paidOrders).toBe(beforeOnlineChannel.paidOrders + 1);
    expect(afterOnlineChannel.sales).toBe(Math.round((beforeOnlineChannel.sales + 4.10) * 100) / 100);
    expect(afterCombinedStore).toEqual(afterPosReport.body.channels.find((row: { channel: string }) => row.channel === 'IN_STORE').totals);
    expect(afterCombinedOnline.body.totals.sales).toBe(Math.round(afterCombinedOnline.body.channels.reduce((sum: number, row: { totals: { sales: number } }) => sum + row.totals.sales, 0) * 100) / 100);
    await page.goto('/vendor/pos/sales-insights');
    await page.getByRole('button', { name: 'Load sales insights' }).click();
    const methods = page.getByRole('region', { name: 'Confirmed tenders by payment method' });
    for (const label of ['Cash', 'Vendor UPI / QR', 'Vendor card terminal', 'Online gateway']) {
      await expect(methods.getByText(label, { exact: true })).toBeVisible();
    }

    const onlineReceiptPath = '/api/v1/customer/orders/' + draft.id + '/receipt';
    const paidOnline = await apiAs(customerPage, customer, onlineReceiptPath);
    expect(paidOnline.status).toBe(200);
    expect(paidOnline.body).toMatchObject({ total: paidPos.total, paymentMethod: 'MOCK_UPI', items: [{
      productId: product.id, quantity: 1, unitPrice: 3.75, discount: 3.74, taxRate: 9.2, tax: 0.35, total: 4.10,
    }] });

    const onlineOrderPath = '/api/v1/customer/orders/' + draft.id;
    const onlineOrder = await apiAs(customerPage, customer, onlineOrderPath);
    expect(onlineOrder.status).toBe(200);
    expect(onlineOrder.body.order).toMatchObject({ id: draft.id, channel: 'ONLINE', status: 'PAID' });
    expect((await apiAs(customerPage, customer, '/api/v1/customer/orders/' + paidPos.id)).status).toBe(404);
    expect((await apiAs(page, admin, pos + '/orders/' + draft.id)).status).toBe(404);

    const otherCustomerContext = await browser.newContext();
    try {
      const otherPage = await otherCustomerContext.newPage();
      const otherCustomer = await signIn(otherPage, demo.customer.username, demo.customer.password);
      expect((await apiAs(otherPage, otherCustomer, onlineOrderPath)).status).toBe(404);
    } finally {
      await otherCustomerContext.close();
    }

    const changedPromotion = await apiAs(page, admin, '/api/v1/vendor/catalog/products/' + product.id + '/promotion',
      'PUT', { percent: 15, reason });
    expect(changedPromotion.status).toBe(200);
    const archived = await apiAs(page, admin, '/api/v1/vendor/products/' + product.id, 'PUT', {
      sku: product.sku, name: product.name + ' revised', description: revisedDescription, price: 12, taxRate: 18, published: false,
      expectedVersion: product.version, reason,
    });
    expect(archived.status, JSON.stringify(archived.body)).toBe(200);
    expect((await apiAs(page, admin, scanPath)).status).toBe(404);
    const hiddenPos = await apiAs(page, admin, pos + '/catalogue' + query);
    expect(hiddenPos.status).toBe(200);
    expect(hiddenPos.body.items).toEqual([]);
    const hiddenOnline = await request.get(storefront + '/catalogue' + query);
    expect(hiddenOnline.ok()).toBeTruthy();
    expect((await hiddenOnline.json()).items).toEqual([]);
    expect((await request.get(detailPath)).status()).toBe(404);
    expect((await apiAs(customerPage, customer, '/api/v1/customer/cart/items', 'POST',
      { productId: product.id, quantity: 1 })).status).toBe(404);

    const recoveredPos = await apiAs(page, admin, pos + '/receipts/' + paidPos.id);
    const recoveredOnline = await apiAs(customerPage, customer, onlineReceiptPath);
    expect(recoveredPos.status).toBe(200);
    expect(recoveredPos.body.items).toEqual(paidPos.items);
    const copy = await apiAs(page, admin, pos + '/receipts/' + paidPos.id + '/reprint', 'POST', { reason: 'Requested copy' });
    expect(copy.status).toBe(200);
    expect(copy.body.items).toEqual(paidPos.items);
    await page.goto('/vendor/pos/sales-history');
    await page.getByLabel('Order reference or receipt').fill(paidPos.id);
    await page.getByRole('button', { name: /Load order history|Apply history filters/ }).click();
    await page.getByRole('button', { name: 'Open receipt ' + paidPos.receipt_number, exact: true }).click();
    const savedReceipt = page.getByRole('region', { name: 'Sale receipt' });
    await expect(savedReceipt.getByText(description, { exact: true })).toBeVisible();
    await expect(savedReceipt.getByText(revisedDescription, { exact: true })).toHaveCount(0);
    expect(recoveredOnline.status).toBe(200);
    expect(recoveredOnline.body.items).toEqual(paidOnline.body.items);
  } finally {
    try {
      if (customer) {
        if (draftId) {
          const existing = await apiAs(customerPage, customer, drafts + '/' + draftId);
          if (existing.status === 200 && existing.body.status === 'DRAFT') {
            const cancelled = await apiAs(customerPage, customer, drafts + '/' + draftId + '/cancel', 'POST', { reason });
            expect.soft(cancelled.status).toBe(200);
          }
        }
        const cart = await apiAs(customerPage, customer, '/api/v1/customer/cart');
        if (cart.status === 200 && cart.body.items.some((line: { productId: number }) => line.productId === product.id)) {
          const removed = await apiAs(customerPage, customer, '/api/v1/customer/cart/items/' + product.id, 'DELETE');
          expect.soft(removed.status).toBe(200);
        }
      }
    } finally {
      await customerContext.close();
    }
  }
});
