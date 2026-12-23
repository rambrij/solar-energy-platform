import { test, expect, type Page } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { apiAs, demo, ensureCustomSalesRole, signIn } from './helpers';

async function scanPosMainAt(page: Page, width: number, label: string) {
  await page.setViewportSize({ width, height: 900 });
  const results = await new AxeBuilder({ page })
    .include('main')
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(results.violations.map(item => ({
    id: item.id,
    impact: item.impact,
    help: item.help,
    nodes: item.nodes.map(node => ({ target: node.target, failureSummary: node.failureSummary })),
  })), label + ' ' + width + 'px WCAG 2.2 AA').toEqual([]);

  const layout = await page.evaluate(() => ({
    viewport: document.documentElement.clientWidth,
    document: document.documentElement.scrollWidth,
  }));
  expect(layout.document, label + ' ' + width + 'px horizontal overflow')
    .toBeLessThanOrEqual(layout.viewport);
}

test('Solar home and the selected catalogue are available without login', async ({ page, request }) => {
  const storefrontResponse = await request.get('/api/v1/marketplace/storefront');
  expect(storefrontResponse.status()).toBe(200);
  const selectedSeller = await storefrontResponse.json() as { slug: string; name: string };
  expect(selectedSeller.slug).toBeTruthy();
  expect(selectedSeller.name).toBeTruthy();

  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Make more of every sunrise.' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Vendor products' })).toHaveCount(0);
  await expect(page.getByText(selectedSeller.name, { exact: true })).toHaveCount(0);
  const openMainNavigation = async () => {
    const navigation = page.getByRole('navigation', { name: 'Main navigation' });
    if (!(await navigation.isVisible().catch(() => false))) {
      await page.locator('.marketplace-menu > summary').click();
    }
    await expect(navigation).toBeVisible();
    return navigation;
  };
  let header = await openMainNavigation();
  await expect(header.getByRole('link', { name: 'Solar Technology', exact: true })).toHaveCount(0);
  await expect(header.getByRole('link', { name: 'Mounting Guide', exact: true })).toHaveCount(0);
  let productsLink = header.getByRole('link', { name: 'Products', exact: true });
  await productsLink.click();
  const selectedStoreUrl = new RegExp('/vendors/' + selectedSeller.slug + '/products');
  await expect(page).toHaveURL(selectedStoreUrl);
  await expect(page.getByRole('heading', { name: 'Solar Products', level: 1 })).toBeVisible();
  header = await openMainNavigation();
  productsLink = header.getByRole('link', { name: 'Products', exact: true });
  const catalogue = page.getByRole('region', { name: 'Vendor products' });
  await expect(catalogue).toBeVisible();
  await expect(catalogue.getByRole('heading', { name: selectedSeller.name })).toHaveCount(0);
  await expect(catalogue.getByText('Sign in with a customer account to add products to your cart.')).toHaveCount(0);
  await expect(productsLink).toHaveAttribute('href', `/vendors/${selectedSeller.slug}/products`);
  const categoryToggle = header.getByRole('button', { name: 'Product categories' });
  if (await page.evaluate(() => window.matchMedia('(min-width: 1050px)').matches)) {
    await page.getByRole('heading', { name: 'Solar Products', level: 1 }).hover();
    await productsLink.hover();
  } else {
    await categoryToggle.click();
  }
  await expect(categoryToggle).toHaveAttribute('aria-expanded', 'true');
  await expect(header.getByRole('link', { name: 'All products' })).toBeVisible();
  await expect(catalogue.getByRole('navigation', { name: 'Product categories' })).toBeHidden();
  // Close the header flyout through its supported toggle before activating
  // the catalogue's separate category disclosure (hover does not focus the toggle).
  if (await categoryToggle.getAttribute('aria-expanded') === 'true') await categoryToggle.click();
  await expect(categoryToggle).toHaveAttribute('aria-expanded', 'false');
  await catalogue.locator('summary').filter({ hasText: 'Browse by category' }).click();
  await expect(catalogue.getByRole('navigation', { name: 'Product categories' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Vendors', exact: true })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Helio Rural Energy', exact: true })).toHaveCount(0);
  await expect(catalogue.getByRole('button', { name: /add or update.*in cart/i })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Store POS' })).toHaveCount(0);

  header = await openMainNavigation();
  await header.getByRole('link', { name: 'Solar Packages' }).click();
  await expect(page).toHaveURL(new RegExp(`/vendors/${selectedSeller.slug}/solar-packages$`));
  await expect(page.getByRole('heading', { name: 'Solar packages', level: 1 })).toBeVisible();
  await expect(catalogue).toHaveCount(0);

  for (const removedPath of ['/shop/solar-packages', '/shop/solar-packages/961007']) {
    await page.goto(removedPath);
    expect(new URL(page.url()).pathname).toBe(removedPath);
    await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible();
  }

  // A public slug is not permission to select an unselected tenant. The
  // canonical application route must not redirect or expose another seller.
  await page.goto('/vendors/helio-rural/products');
  await expect(page).toHaveURL(new RegExp('/vendors/helio-rural/products'));
  await expect(page.getByRole('heading', { name: 'Storefront not found', level: 2 })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Vendor products' })).toHaveCount(0);

  expect((await request.get('/api/v1/customer/cart')).status()).toBe(401);
  expect((await request.get('/api/v1/vendor/pos/sessions/active')).status()).toBe(401);
  expect((await request.get('/api/v1/marketplace/vendors/helio-rural/catalogue')).status()).toBe(404);
  expect((await request.get('/api/v1/marketplace/vendors/helio-rural/packages')).status()).toBe(404);
});

test('Landing resource links open Products and both solar guides from the homepage', async ({ page }) => {
  for (const width of [390, 1440]) {
    await page.setViewportSize({ width, height: 720 });
    for (const destination of [
      { link: 'Browse solar products', pathname: /\/vendors\/[^/]+\/products$/, title: 'Solar Products' },
      { link: 'Read the Technology Guide', pathname: /\/solar-technology$/, title: 'Solar Technology' },
      { link: 'Mounting Structures', pathname: /\/mounting-structures$/, title: 'Mounting Guide' },
    ]) {
      await page.goto('/');
      const link = page.getByRole('link', { name: destination.link, exact: true });
      await expect.poll(async () => {
        // The public storefront bootstrap can replace a link while resolving the seller.
        try {
          await link.scrollIntoViewIfNeeded({ timeout: 750 });
          return await page.evaluate(() => window.scrollY);
        } catch {
          return 0;
        }
      }).toBeGreaterThan(0);
      await link.click();
      await expect(page).toHaveURL(destination.pathname);
      await expect(page.getByRole('heading', { name: destination.title, level: 1 })).toBeInViewport();
      await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(0);
      await expect(page.getByRole('main')).toBeFocused();
    }
  }
});

test('Customer homepage Cart and My Dashboard shortcuts remain responsive and keep their routes', async ({ page }) => {
  await signIn(page, demo.customer.username, demo.customer.password);
  for (const width of [390, 1440]) {
    await page.setViewportSize({ width, height: 844 });
    await page.goto('/');
    const shortcuts = page.getByRole('navigation', { name: 'Customer shortcuts' });
    await expect(shortcuts.getByRole('link', { name: 'Cart' })).toHaveAttribute('href', '/customer/cart');
    await expect(shortcuts.getByRole('link', { name: 'My Dashboard' })).toHaveAttribute('href', '/customer/dashboard');
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(overflow, `customer homepage horizontal overflow at ${width}px`).toBe(false);
  }
});

test('Solar home fits mobile and tablet widths and links to the quote form from the page', async ({ page }) => {
  for (const width of [320, 390, 768, 1050, 1440]) {
    await page.setViewportSize({ width, height: 850 });
    await page.goto('/');
    await expect(page.getByRole('heading', { level: 1, name: 'Make more of every sunrise.' })).toBeVisible();
    await expect.poll(() => page.getByRole('img', { name: 'Solar panels installed on a rooftop' }).evaluate(
      (image: HTMLImageElement) => image.naturalWidth,
    )).toBeGreaterThan(0);
    const layout = await page.evaluate(() => ({ content: document.documentElement.scrollWidth, viewport: window.innerWidth }));
    expect(layout.content, `Unexpected horizontal overflow at ${width}px`).toBeLessThanOrEqual(layout.viewport);
  }
  await page.setViewportSize({ width: 320, height: 850 });
  await page.getByText('☰ Menu', { exact: true }).click();
  const nav = page.getByRole('navigation', { name: 'Main navigation' });
  await expect(nav.getByRole('link', { name: 'About' })).toBeVisible();
  await expect(nav.getByRole('link', { name: 'Request a Quote / Survey' })).toHaveCount(0);
  const menuBounds = await nav.boundingBox();
  expect(menuBounds?.x).toBeGreaterThanOrEqual(0);
  expect(menuBounds!.x + menuBounds!.width).toBeLessThanOrEqual(320);
  await page.getByText('☰ Menu', { exact: true }).click();
  await page.getByRole('main').getByRole('link', { name: 'Request a Quote / Survey' }).click();
  await expect(page).toHaveURL(/\/request-quote$/);
  await expect(page.getByLabel('What do you need?')).toBeVisible();
  await expect(nav).toBeHidden();
});

test('Anonymous visitor: Vendor POS explains the required staff sign-in and hides customer registration', async ({ page }) => {
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Sign in to Store POS' })).toBeVisible();
  await expect(page.getByText(/authorized Vendor Admins and Vendor Employees/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('form', { name: 'Vendor sign in' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Create a customer account' })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toHaveCount(0);
});

test('Vendor Admin: route refresh, browser history, mobile navigation and cross-tenant resistance', async ({ page, browser }) => {
  const token = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.goto('/vendor/pos/products');
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
  const own = await apiAs(page, token, '/api/v1/vendor/products?page=0&size=100');
  const forged = await apiAs(page, token, '/api/v1/vendor/products?page=0&size=100&tenantId=920001');
  expect(own.status).toBe(200);
  expect(forged.status).toBe(200);
  expect(forged.body.items.map((item: { id: number }) => item.id)).toEqual(own.body.items.map((item: { id: number }) => item.id));
  const vendorBContext = await browser.newContext();
  try {
    const vendorBPage = await vendorBContext.newPage();
    const vendorBToken = await signIn(vendorBPage, demo.vendorBAdmin.username, demo.vendorBAdmin.password);
    const vendorBProducts = await apiAs(vendorBPage, vendorBToken, '/api/v1/vendor/products?page=0&size=100');
    expect(vendorBProducts.status).toBe(200);
    const foreignProduct = vendorBProducts.body.items[0];
    expect(foreignProduct, 'the second local vendor has a seeded catalogue').toBeTruthy();
    const foreignUpdate = await apiAs(page, token, '/api/v1/vendor/products/' + foreignProduct.id, 'PUT', {
      sku: foreignProduct.sku, barcode: foreignProduct.barcode, name: foreignProduct.name,
      price: foreignProduct.price, taxRate: foreignProduct.taxRate, published: foreignProduct.published,
      categoryId: foreignProduct.categoryId, expectedVersion: foreignProduct.version,
      reason: 'P2-01 Vendor A must not update Vendor B product',
    });
    expect(foreignUpdate.status).toBe(404);
    const unchanged = await apiAs(vendorBPage, vendorBToken, '/api/v1/vendor/products?page=0&size=100');
    expect(unchanged.status).toBe(200);
    expect(unchanged.body.items.find((item: { id: number }) => item.id === foreignProduct.id)).toMatchObject({
      id: foreignProduct.id, sku: foreignProduct.sku, name: foreignProduct.name, version: foreignProduct.version,
    });
  } finally {
    await vendorBContext.close();
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('button', { name: 'Open workspace menu' }).click();
  const navigation = page.getByRole('navigation', { name: 'Workspace sections' });
  await expect(navigation.getByRole('link', { name: 'Manage Products' })).toBeVisible();
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
  await navigation.getByRole('button', { name: /^POS/ }).click();
  await page.getByRole('link', { name: 'Sales History' }).click();
  await expect(page).toHaveURL(/sales-history/);
  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
});

test('Custom Sales role: product read is allowed while product creation returns 403', async ({ page }) => {
  const adminToken = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await ensureCustomSalesRole(page, adminToken);
  await page.getByRole('button', { name: 'Sign out' }).click();
  const salesToken = await signIn(page, demo.salesExecutive.username, demo.salesExecutive.password);
  await page.goto('/vendor/pos/products');
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
  const before = await apiAs(page, salesToken, '/api/v1/vendor/products?page=0&size=100');
  expect(before.status).toBe(200);
  const denied = await apiAs(page, salesToken, '/api/v1/vendor/products', 'POST', { sku: 'P2-01-DENIED-SALES-CREATE', name: 'Must Not Be Created', price: 1, taxRate: 0, published: false, expectedVersion: 0, reason: 'Verify custom Sales role cannot create products' });
  expect(denied.status).toBe(403);
  const after = await apiAs(page, salesToken, '/api/v1/vendor/products?page=0&size=100');
  expect(after.status).toBe(200);
  expect(after.body.items.map((item: { id: number }) => item.id)).toEqual(before.body.items.map((item: { id: number }) => item.id));
});

test('Cashier: POS session entry is allowed, administration routes stay hidden on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, demo.cashier.username, demo.cashier.password);
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Roles & Permissions' })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Manage Products' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Open workspace menu' }).click();
  await expect(page.getByRole('navigation', { name: 'Workspace sections' }).getByRole('link', { name: 'Cashier Session' })).toBeVisible();
  await page.goto('/vendor/pos/products');
  await expect(page.getByRole('alert')).toContainText('Access denied');
});

test('Accountant: reporting is available but inventory receipt access is denied', async ({ page }) => {
  const token = await signIn(page, demo.accountant.username, demo.accountant.password);
  await page.goto('/vendor/pos/sales-insights');
  await expect(page.getByRole('heading', { name: 'Sales Insights', level: 1 })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Receive Stock' })).toHaveCount(0);
  const denied = await apiAs(page, token, '/api/v1/vendor/inventory/receipts');
  expect(denied.status).toBe(403);
});

test('Platform Super Admin: platform workspace works and vendor POS context is rejected', async ({ page, request }) => {
  const token = await signIn(page, demo.platformAdmin.username, demo.platformAdmin.password);
  await page.goto('/platform');
  await expect(page.getByRole('link', { name: 'Platform overview' })).toBeVisible();
  const metrics = page.getByRole('region', { name: 'Subscriptions by status' });
  await expect(metrics.getByText('ACTIVE', { exact: true })).toBeVisible();
  const activeSubscriptionCount = metrics.locator('article').filter({ hasText: /^ACTIVE/ }).locator('strong');
  await expect(activeSubscriptionCount).toHaveText(/^[1-9]\d*$/);
  await expect(page.getByRole('link', { name: 'Tenant subscriptions' })).toBeVisible();
  await page.getByRole('button', { name: /^Tenants/ }).click();
  await expect(page.getByRole('heading', { name: 'Tenant directory' })).toBeVisible();
  await expect(page.getByText('Saumya Solar Rooftops', { exact: true })).toBeVisible();
  const tenant = page.getByRole('row').filter({ hasText: 'saumya-rooftops' });
  await tenant.getByRole('button', { name: 'Edit profile' }).click();
  await expect(page.getByRole('heading', { name: 'Edit vendor profile' })).toBeVisible();
  const termsAcceptance = page.getByLabel('Record confirmed vendor terms acceptance');
  // The browser projects share the disposable E2E database. The first project
  // records acceptance; later projects must preserve that recorded state even
  // when the one-time acceptance control is no longer offered.
  if (await termsAcceptance.count()) await termsAcceptance.check();
  await page.getByRole('button', { name: 'Save vendor profile' }).click();
  await expect(page.getByText('Vendor profile updated.', { exact: true })).toBeVisible();
  await expect(tenant.getByText('Unrecorded', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: /^Configuration/ }).click();
  await expect(page.getByRole('heading', { name: 'Global platform configuration' })).toBeVisible();
  await page.getByLabel('Category').selectOption('EMAIL_TEMPLATE');
  await page.getByLabel('Template key').fill('E2E_NOTICE');
  await page.getByLabel('Email subject').fill('Platform notice');
  await page.getByLabel('Email body').fill('Platform maintenance notice.');
  await page.getByRole('button', { name: 'Save configuration' }).click();
  await expect(page.getByText('EMAIL_TEMPLATE.E2E_NOTICE', { exact: true })).toBeVisible();
  await page.getByRole('row').filter({ hasText: 'EMAIL_TEMPLATE.E2E_NOTICE' }).getByRole('button', { name: 'Edit template' }).click();
  await expect(page.getByLabel('Email subject')).toHaveValue('Platform notice');
  await page.getByLabel('Category').selectOption('INTEGRATION');
  await page.getByRole('button', { name: 'Configure MFA mail adapter' }).click();
  await page.getByLabel('MFA mail adapter').selectOption('DISABLED');
  await page.getByRole('button', { name: 'Save configuration' }).click();
  const adapter = page.getByRole('row').filter({ hasText: 'INTEGRATION.PLATFORM_MFA_MAIL.ADAPTER' });
  await expect(adapter.getByText('DISABLED', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Configure MFA mail adapter' }).click();
  await page.getByLabel('MFA mail adapter').selectOption('SMTP');
  await page.getByRole('button', { name: 'Save configuration' }).click();
  await expect(adapter.getByText('SMTP', { exact: true })).toBeVisible();
  expect((await request.get('http://127.0.0.1:8025/api/v1/messages')).ok()).toBeTruthy();
  await expect(page.getByRole('button', { name: /^Platform identities/ })).toBeVisible();
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeVisible();
  await expect(page.getByText(/Platform identity/)).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toHaveCount(0);
  expect((await apiAs(page, token, '/api/v1/vendor/pos/sessions/active')).status).toBe(403);
  await page.goto('/customer/cart');
  await expect(page.getByRole('alert')).toContainText('Access denied');
  expect((await apiAs(page, token, '/api/v1/customer/cart')).status).toBe(403);
});

test('Platform subscription assignment uses the selected plan version and calendar interval', async ({ page }) => {
  const token = await signIn(page, demo.platformAdmin.username, demo.platformAdmin.password);
  const plans = await apiAs(page, token, '/api/v1/platform/subscription-plans');
  expect(plans.status).toBe(200);
  const plan = plans.body.find((item: {planKey: string}) => item.planKey === 'local-demo-unlimited');
  expect(plan).toBeTruthy();

  const slug = `e2e-billing-window-${Date.now()}`;
  const onboarded = await apiAs(page, token, '/api/v1/platform/tenants', 'POST', {
    slug, name: 'Billing window fixture', legalName: 'Billing window fixture',
    initialVendorAdminUsername: `${slug}@somya.local`,
  });
  expect(onboarded.status).toBe(201);

  const path = `/api/v1/platform/tenants/${onboarded.body.tenant.id}/subscription`;
  const assignment = {
    planId: plan.id, periodStart: '2028-01-31', usePlanInterval: true, reason: 'Browser billing interval verification',
  };
  const stale = await apiAs(page, token, path, 'POST', {...assignment,expectedPlanVersion:plan.currentVersion+1});
  expect(stale.status).toBe(409);
  const created = await apiAs(page, token, path, 'POST', {...assignment,expectedPlanVersion:plan.currentVersion});
  expect(created.status).toBe(200);
  expect(created.body).toMatchObject({
    status:'PENDING',planVersion:plan.currentVersion,periodStart:'2028-01-31',periodEnd:'2028-02-29',
  });
});

test('Customer: purchase history opens only in the customer marketplace context', async ({ page }) => {
  await signIn(page, demo.customer.username, demo.customer.password);
  const openCustomerNavigation = async () => {
    const toggle = page.getByRole('button', { name: 'Open workspace menu' });
    if (await toggle.isVisible().catch(() => false)) await toggle.click();
    const navigation = page.getByRole('navigation', { name: 'Workspace sections' });
    await expect(navigation).toBeVisible();
    return navigation;
  };
  await page.goto('/customer/purchases');
  await expect(page.getByRole('heading', { name: 'Your Purchases', level: 1 })).toBeVisible();
  let customerNavigation = await openCustomerNavigation();
  await expect(customerNavigation.getByRole('link', { name: 'Your Purchases' })).toBeVisible();
  await page.goto('/vendors/saumya-rooftops/products');
  await expect(page.getByLabel('Active actor context')).toContainText('Customer');
  customerNavigation = await openCustomerNavigation();
  const purchasesToggle = customerNavigation.getByRole('button', { name: /^Purchases/ });
  if (await purchasesToggle.getAttribute('aria-expanded') !== 'true') await purchasesToggle.click();
  await expect(customerNavigation.getByRole('link', { name: 'Your Purchases' })).toHaveAttribute('href', '/customer/purchases');
  const documentStart = await page.evaluate(() => performance.timeOrigin);
  await expect(page.locator('.marketplace-header-links').getByRole('link', { name: /^Cart/ })).toHaveCount(0);
  const cartToggle = customerNavigation.getByRole('button', { name: /^Cart/ });
  if (await cartToggle.getAttribute('aria-expanded') !== 'true') await cartToggle.click();
  await customerNavigation.getByRole('link', { name: 'Cart', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Customer cart' })).toBeVisible();
  await page.getByRole('link', { name: 'Saumya Solar ENERGY FOR A BRIGHTER TOMORROW home', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Make more of every sunrise.' })).toBeVisible();
  const mainNavigation = page.getByRole('navigation', { name: 'Main navigation' });
  if (!(await mainNavigation.isVisible().catch(() => false))) {
    await page.locator('.marketplace-menu > summary').click();
  }
  await expect(mainNavigation.getByRole('link', { name: 'Products', exact: true }))
    .toHaveAttribute('href', '/vendors/saumya-rooftops/products');
  expect(await page.evaluate(() => performance.timeOrigin)).toBe(documentStart);
});

test('Customer: adds a catalogue product to the server cart without disabling other products', async ({ page }) => {
  const token = await signIn(page, demo.customer.username, demo.customer.password);
  const existingCart = await apiAs(page, token, '/api/v1/customer/cart');
  expect(existingCart.status).toBe(200);
  for (const line of existingCart.body.items ?? []) {
    const removed = await apiAs(page, token, `/api/v1/customer/cart/items/${line.productId}`, 'DELETE');
    expect(removed.status).toBe(200);
  }
  for (const line of existingCart.body.packages ?? []) {
    const removed = await apiAs(page, token, `/api/v1/customer/cart/packages/${line.packageId}`, 'DELETE');
    expect(removed.status).toBe(200);
  }

  await page.goto('/vendors/saumya-rooftops/products');
  const catalogue = page.getByRole('region', { name: 'Vendor products' });
  await expect(catalogue).toBeVisible();
  // The region is rendered before the catalogue request completes. Wait for the real
  // server result and product controls before searching for an in-stock product.
  await expect(catalogue.getByText(/^\d+ products found$/)).toBeVisible();
  const cards = catalogue.locator('ul.product-grid > li.product-card');
  await expect.poll(async () => {
    let enabledActions = 0;
    const cardCount = await cards.count();
    for (let index = 0; index < cardCount; index += 1) {
      const addAction = cards.nth(index).getByRole('button', { name: 'Add to Cart' });
      if (await addAction.count() > 0 && await addAction.isEnabled()) enabledActions += 1;
    }
    return enabledActions;
  }, { timeout: 10000 }).toBeGreaterThanOrEqual(2);
  let targetIndex = -1;
  let otherIndex = -1;
  for (let index = 0; index < await cards.count(); index += 1) {
    const button = cards.nth(index).getByRole('button', { name: 'Add to Cart' });
    if (await button.count() && await button.isEnabled()) {
      if (targetIndex < 0) targetIndex = index;
      else { otherIndex = index; break; }
    }
  }
  expect(targetIndex, 'the selected seller should expose an in-stock product').toBeGreaterThanOrEqual(0);
  expect(otherIndex, 'at least two in-stock products should be available for the interaction check').toBeGreaterThanOrEqual(0);

  const targetCard = cards.nth(targetIndex);
  const otherCard = cards.nth(otherIndex);
  const productName = (await targetCard.getByRole('heading', { level: 3 }).textContent())?.trim() ?? '';
  const addButton = targetCard.getByRole('button', { name: 'Add to Cart' });
  const otherAddButton = otherCard.getByRole('button', { name: 'Add to Cart' });

  await page.route('**/api/v1/customer/cart/items', async route => {
    await new Promise(resolve => setTimeout(resolve, 400));
    await route.continue();
  });
  const writeResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/items') && response.request().method() === 'POST');
  await addButton.click();
  await expect(addButton).toHaveAttribute('aria-busy', 'true');
  await expect(addButton).toBeDisabled();
  await expect(otherAddButton).toBeEnabled();

  const response = await writeResponse;
  expect(response.status(), 'customer cart write must be accepted by the backend').toBe(200);
  const requestBody = response.request().postDataJSON() as { productId: number; quantity: number };
  const savedCart = await response.json() as { items: Array<{ productId: number; name: string; quantity: number }> };
  expect(requestBody.quantity).toBe(1);
  expect(savedCart.items.some(line => line.productId === requestBody.productId && line.quantity === 1)).toBe(true);
  await expect(page.getByRole('status').filter({ hasText: 'Cart updated:' })).toContainText(productName);

  // Reload from the customer workspace to prove the item was persisted, not just rendered optimistically.
  await page.goto('/customer/cart');
  const cartRegion = page.getByRole('region', { name: 'Customer cart' });
  await expect(cartRegion.getByRole('heading', { name: productName })).toBeVisible();
  await expect(cartRegion.getByRole('spinbutton', { name: 'Quantity' })).toHaveValue('1');

  const updateResponsePromise = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/items') && response.request().method() === 'POST');
  await cartRegion.getByRole('button', { name: 'Increase quantity' }).click();
  const updateResponse = await updateResponsePromise;
  expect(updateResponse.status(), 'customer cart quantity update must be accepted by the backend').toBe(200);
  const updatedCart = await updateResponse.json() as { items: Array<{ productId: number; quantity: number }> };
  expect(updatedCart.items.some(line => line.productId === requestBody.productId && line.quantity === 2)).toBe(true);

  await page.goto('/customer/cart');
  const reloadedCart = page.getByRole('region', { name: 'Customer cart' });
  await expect(reloadedCart.getByRole('heading', { name: productName })).toBeVisible();
  await expect(reloadedCart.getByRole('spinbutton', { name: 'Quantity' })).toHaveValue('2');
});

test('Expired refresh session: protected POS route returns to the sign-in boundary', async ({ page }) => {
  await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.goto('/vendor/pos/products');
  await page.route('**/api/v1/auth/refresh', route => route.fulfill({ status: 401, contentType: 'application/json', body: '{}' }));
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Sign in to Store POS' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('form', { name: 'Vendor sign in' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Create a customer account' })).toHaveCount(0);
});
test('Cashier: resume assigned register, scan a barcode and complete a guest cash sale', async ({ page }) => {
  const token = await signIn(page, demo.cashier.username, demo.cashier.password);
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toBeVisible();

  const activeBefore = await apiAs(page, token, '/api/v1/vendor/pos/sessions/active');
  expect(activeBefore.status).toBe(200);
  expect(Array.isArray(activeBefore.body)).toBe(true);

  const directory = await apiAs(page, token, '/api/v1/vendor/pos/registers?page=0&size=12');
  expect(directory.status, JSON.stringify(directory.body)).toBe(200);
  const existingSession = activeBefore.body.find((session: { state: string }) => session.state === 'OPEN');
  const assignedRegister = directory.body.items.find((item: { id: number; available: boolean }) =>
    existingSession ? item.id === existingSession.registerId : item.available);
  expect(assignedRegister, JSON.stringify({ directory: directory.body, active: activeBefore.body })).toBeTruthy();

  let sessionId: string;
  if (existingSession) {
    sessionId = existingSession.id;
  } else {
    const opened = await apiAs(page, token, '/api/v1/vendor/pos/sessions', 'POST', {
      registerId: assignedRegister.id,
      openingFloat: 0,
    });
    expect(opened.status, JSON.stringify(opened.body)).toBe(200);
    expect(opened.body.id).toBeTruthy();
    sessionId = opened.body.id;
    const activeAfter = await apiAs(page, token, '/api/v1/vendor/pos/sessions/active');
    expect(activeAfter.status).toBe(200);
    expect(activeAfter.body).toContainEqual(expect.objectContaining({
      id: sessionId,
      registerId: assignedRegister.id,
      state: 'OPEN',
    }));
  }

  await page.reload();
  const resume = page.getByRole('button', { name: /^Resume register/ });
  await expect.poll(async () => (await resume.count()) > 0, { timeout: 15_000 }).toBe(true);
  await resume.first().click();

  const catalogue = await apiAs(page, token, '/api/v1/vendor/pos/catalogue?inStock=true&page=0&size=48');
  expect(catalogue.status).toBe(200);
  const product = catalogue.body.items.find((item: { barcode: string | null }) => item.barcode);
  expect(product).toBeTruthy();

  await page.setViewportSize({ width: 390, height: 844 });
  const scanner = page.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
  await scanner.fill(product.barcode);
  const scanned = page.waitForResponse(response => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/vendor/pos/catalogue/scan' && url.searchParams.get('code') === product.barcode;
  });
  await scanner.press('Enter');
  expect((await scanned).status()).toBe(200);
  await expect(page.getByText('Added ' + product.name, { exact: true })).toBeVisible();
  await expect(scanner).toBeFocused();
  await expect(scanner).toHaveValue('');

  for (const width of [390, 768, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(scanner).toBeVisible();
    await expect.poll(() => page.evaluate(() =>
      document.documentElement.scrollWidth - document.documentElement.clientWidth
    )).toBeLessThanOrEqual(0);
  }

  await page.getByRole('link', { name: 'Current Bill' }).click();
  await expect(page.getByRole('heading', { name: 'Current sale', level: 2 })).toBeVisible();
  await expect(page.getByText(product.name, { exact: true })).toBeVisible();
  for (const width of [390, 768, 1280]) {
    await scanPosMainAt(page, width, 'POS current sale');
  }
  await page.getByLabel('Cash received', { exact: true }).fill('1000000');
  await page.getByRole('button', { name: 'Complete cash sale' }).click();
  const receipt = page.getByRole('region', { name: 'Sale receipt' });
  await expect(receipt.getByText('Vendor sale receipt')).toBeVisible({ timeout: 30_000 });
  await expect(receipt.getByText(product.name, { exact: true })).toBeVisible();
  for (const width of [390, 768, 1280]) {
    await scanPosMainAt(page, width, 'POS sale receipt');
    await expect(receipt.getByText(product.name, { exact: true })).toBeVisible();
  }
});
test('Revoked custom Sales role loses existing bearer access and protected route after refresh', async ({ page, browser }) => {
  const adminContext = await browser.newContext();
  try {
    const adminPage = await adminContext.newPage();
    const adminToken = await signIn(adminPage, demo.vendorAdmin.username, demo.vendorAdmin.password);
    await ensureCustomSalesRole(adminPage, adminToken);
    const salesToken = await signIn(page, demo.salesExecutive.username, demo.salesExecutive.password);
    await page.goto('/vendor/pos/products');
    await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
    const revoked = await apiAs(adminPage, adminToken, '/api/v1/vendor/employees/' + encodeURIComponent(demo.salesExecutive.username) + '/roles', 'PUT', { roleIds: [], reason: 'Verify P2-01 permission revocation' });
    expect(revoked.status).toBe(200);
    const staleTokenRequest = await apiAs(page, salesToken, '/api/v1/vendor/products?page=0&size=20');
    expect(staleTokenRequest.status).toBe(403);
    await page.reload();
    await expect(page.getByRole('alert')).toContainText('Access denied');
  } finally {
    await adminContext.close();
  }
});

test('Customer: direct vendor POS deep link explains the separate Vendor workspace boundary', async ({ page }) => {
  const token = await signIn(page, demo.customer.username, demo.customer.password);
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeVisible();
  await expect(page.getByText(/Global Customer identity/)).toBeVisible();
  expect((await apiAs(page, token, '/api/v1/vendor/pos/sessions/active')).status).toBe(403);
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Manage Products' })).toHaveCount(0);
});

test('Vendor Admin: direct Platform workspace URL is rejected by the platform actor boundary', async ({ page }) => {
  await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.goto('/platform');
  await expect(page.getByRole('alert')).toContainText('Platform access denied');
});


test('P3-01: mobile navigation supports keyboard dismissal, focus restoration and drawer navigation', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.goto('/vendor/pos/products/SKU-204/details?tab=stock');
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
  await expect(page.getByRole('navigation', { name: 'Breadcrumb' }).getByText('Catalogue & Inventory')).toBeVisible();

  const toggle = page.locator('.workspace-menu-toggle');
  await expect(toggle).toHaveAccessibleName('Open workspace menu');
  await toggle.focus();
  await page.keyboard.press('Enter');
  await expect(toggle).toHaveAccessibleName('Close workspace menu');
  const close = page.getByRole('button', { name: 'Close workspace navigation' });
  await expect(close).toBeFocused();
  await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  const navigation = page.locator('#' + await toggle.getAttribute('aria-controls'));
  await expect(navigation).toBeVisible();
  const active = navigation.getByRole('link', { name: 'Manage Products' });
  await expect(active).toHaveAttribute('aria-current', 'page');
  await expect(active.locator('.navigation-current-text')).toHaveText('Current page');
  await page.keyboard.press('Shift+Tab');
  // The final permitted control can be a group toggle or a link, depending on grants.
  // Assert against the last focusable control actually rendered for this actor.
  await expect(navigation.locator('a[href]:visible, button:not([disabled]):visible').last()).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(close).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(toggle).toBeFocused();
  await expect(toggle).toHaveAttribute('aria-expanded', 'false');

  await toggle.click();
  await expect(close).toBeFocused();
  await navigation.getByRole('button', { name: /^POS/ }).click();
  await page.getByRole('link', { name: 'Sales History' }).click();
  await expect(page).toHaveURL(/sales-history/);
  await expect(page.getByRole('button', { name: 'Open workspace menu' })).toHaveAttribute('aria-expanded', 'false');
  await expect(page.getByRole('heading', { name: 'Sales History', level: 1 })).toBeVisible();
});

test('P3-01: workspace navigation meets automated WCAG 2.2 AA checks', async ({ page }) => {
  await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/vendor/pos/products');
  await page.getByRole('button', { name: 'Open workspace menu' }).click();
  const mobileResults = await new AxeBuilder({ page })
    .include('.workspace-menu')
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(mobileResults.violations.map(v => ({
    id: v.id,
    impact: v.impact,
    help: v.help,
    nodes: v.nodes.map(n => ({ target: n.target, failureSummary: n.failureSummary })),
  }))).toEqual([]);

  await page.setViewportSize({ width: 1280, height: 900 });
  await page.reload();
  const desktopResults = await new AxeBuilder({ page })
    .include('.workspace-menu')
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(desktopResults.violations.map(v => ({
    id: v.id,
    impact: v.impact,
    help: v.help,
    nodes: v.nodes.map(n => ({ target: n.target, failureSummary: n.failureSummary })),
  }))).toEqual([]);
});

test('P3-01: marketplace customer navigation remains responsive and has no horizontal overflow', async ({ page }) => {
  await signIn(page, demo.customer.username, demo.customer.password);
  for (const viewport of [
    { width: 360, height: 800 }, { width: 390, height: 844 },
    { width: 760, height: 900 }, { width: 761, height: 900 },
    { width: 768, height: 1024 }, { width: 1024, height: 768 }, { width: 1280, height: 900 },
  ]) {
    await page.setViewportSize(viewport);
    await page.goto('/customer/purchases');
    await expect(page.getByRole('heading', { name: 'Your Purchases', level: 1 })).toBeVisible();
    const toggle = page.getByRole('button', { name: 'Open workspace menu' });
    const navigation = page.locator('.workspace-navigation');
    if (viewport.width <= 760) {
      await expect(toggle).toBeVisible();
      await expect(toggle).toHaveAttribute('aria-controls', await navigation.getAttribute('id'));
      await expect(navigation).toBeHidden();
      await toggle.click();
      await expect(page.getByRole('navigation', { name: 'Workspace sections' })).toBeVisible();
      await expect(navigation.getByRole('link', { name: 'Your Purchases' })).toBeVisible();
      await page.keyboard.press('Escape');
      await expect(toggle).toHaveAttribute('aria-expanded', 'false');
    } else {
      await expect(toggle).toBeHidden();
      await expect(navigation.getByRole('link', { name: 'Your Purchases' })).toBeVisible();
    }
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(overflow, `marketplace horizontal overflow at ${viewport.width}x${viewport.height}`).toBe(false);
  }
});

test('P3-01: responsive workspace layouts do not create horizontal page overflow', async ({ page }) => {
  await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  for (const viewport of [{ width: 360, height: 800 }, { width: 390, height: 844 }, { width: 768, height: 1024 }, { width: 1024, height: 768 }, { width: 1280, height: 900 }]) {
    await page.setViewportSize(viewport);
    await page.goto('/vendor/pos/products');
    await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(overflow, `horizontal overflow at ${viewport.width}x${viewport.height}`).toBe(false);
  }
});

test('P3-01: permission revocation removes navigation and denies a direct deep link after refresh', async ({ page }) => {
  const adminToken = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await ensureCustomSalesRole(page, adminToken);
  await page.getByRole('button', { name: 'Sign out' }).click();
  await signIn(page, demo.salesExecutive.username, demo.salesExecutive.password);
  await page.goto('/vendor/pos/products');
  await expect(page.getByRole('heading', { name: 'Manage Products', level: 1 })).toBeVisible();
  const workspaceToggle = page.getByRole('button', { name: 'Open workspace menu' });
  if (await workspaceToggle.isVisible().catch(() => false)) await workspaceToggle.click();
  const salesLink = page.getByRole('link', { name: 'Manage Products' });
  await expect(salesLink).toHaveAttribute('aria-current', 'page');

  const adminContext = await page.context().browser()!.newContext();
  try {
    const adminPage = await adminContext.newPage();
    const freshAdminToken = await signIn(adminPage, demo.vendorAdmin.username, demo.vendorAdmin.password);
    const revoked = await apiAs(adminPage, freshAdminToken, '/api/v1/vendor/employees/' + encodeURIComponent(demo.salesExecutive.username) + '/roles', 'PUT', { roleIds: [], reason: 'P3-01 navigation revocation regression' });
    expect(revoked.status).toBe(200);
  } finally {
    await adminContext.close();
  }
  await page.reload();
  await expect(page.getByRole('alert')).toContainText('Access denied');
  await expect(page.getByRole('link', { name: 'Manage Products' })).toHaveCount(0);
});


test('P3-02: dual Customer/Vendor browser context switching replaces the complete server snapshot', async ({ page, request }) => {
  // Register a fresh Customer identity for every attempt. Playwright retries
  // must not reuse an identity already provisioned as a Vendor Admin by the
  // previous attempt; the customer/vendor coexistence assertion is then tested
  // against this same newly provisioned identity.
  const suffix = Date.now().toString() + '-' + Math.random().toString(36).slice(2, 8);
  const customerUsername = 'p3-02.customer.' + suffix + '@example.test';
  const customerPassword = 'P3-02-browser-context-' + suffix + '!A';
  // page.evaluate uses same-origin fetches below; establish the configured
  // application origin first because a fresh Playwright page starts at about:blank.
  await page.goto('/');
  const registration = await page.evaluate(async credentials => {
    const csrfResponse = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin', cache: 'no-store' });
    const csrf = csrfResponse.ok ? (await csrfResponse.json()).token as string : '';
    const response = await fetch('/api/v1/auth/register', {
      method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', ...(csrf ? { 'X-XSRF-TOKEN': csrf } : {}) },
      body: JSON.stringify({ username: credentials.username, password: credentials.password }),
    });
    let body: any = null;
    try { body = await response.json(); } catch { /* empty response */ }
    return { status: response.status, body };
  }, { username: customerUsername, password: customerPassword });
  expect(registration.status, JSON.stringify(registration.body)).toBe(202);
  expect(registration.body.emailVerificationRequired).toBe(true);
  let messageId = '';
  await expect.poll(async () => {
    const result = await request.get('http://127.0.0.1:8025/api/v1/search?query=' + encodeURIComponent('to:' + customerUsername));
    expect(result.ok()).toBeTruthy();
    const mailbox = await result.json() as { messages: Array<{ ID: string; To: Array<{ Address: string }> }> };
    messageId = mailbox.messages.find(message => message.To.some(address => address.Address.toLowerCase() === customerUsername.toLowerCase()))?.ID ?? '';
    return messageId;
  }, { timeout: 15_000, intervals: [250, 500, 1_000] }).not.toBe('');
  const messageResponse = await request.get('http://127.0.0.1:8025/api/v1/message/' + messageId);
  expect(messageResponse.ok()).toBeTruthy();
  const verificationMessage = await messageResponse.json() as { Text: string };
  const verificationMatch = verificationMessage.Text.match(/https?:\/\/[^\s<>"]+/);
  expect(verificationMatch).toBeTruthy();
  const verificationUrl = verificationMatch![0].replace(/[),.]+$/, '');
  expect(new URL(verificationUrl).pathname).toBe('/verify-email');
  const verificationResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/email-verification/verify') &&
    response.request().method() === 'POST'
  );
  await page.goto(verificationUrl);
  const verificationResult = await verificationResponse;
  expect(verificationResult.status(), await verificationResult.text()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Email verified' })).toBeVisible();

  // The verification page is intentionally a public confirmation screen. Return
  // to the application home before using the sign-in helper to open the login UI.
  await page.goto('/');
  const platformToken = await signIn(page, demo.platformAdmin.username, demo.platformAdmin.password);
  const created = await apiAs(page, platformToken, '/api/v1/platform/tenants', 'POST', {
    slug: 'dual-context-' + suffix,
    name: 'Dual Context Browser Tenant',
    legalName: 'Dual Context Browser Tenant Ltd',
    contactEmail: 'dual-context@example.test',
    contactPhone: '',
    taxIdentifier: '',
    address: '',
    initialVendorAdminUsername: customerUsername,
  });
  expect(created.status, JSON.stringify(created.body)).toBe(201);
  const tenantId = Number(created.body.tenant.id);
  expect(tenantId).toBeGreaterThan(0);
  expect(created.body.vendorAdminUsername).toBe(customerUsername);
  expect(created.body.accountAlreadyActive).toBe(true);

  const review = await apiAs(page, platformToken, `/api/v1/platform/tenants/${tenantId}/lifecycle`, 'POST', {
    status: 'UNDER_REVIEW',
    reason: 'P3-02 browser actor-context fixture onboarding review',
  });
  expect(review.status, JSON.stringify(review.body)).toBe(200);
  const activate = await apiAs(page, platformToken, `/api/v1/platform/tenants/${tenantId}/lifecycle`, 'POST', {
    status: 'ACTIVE',
    reason: 'P3-02 browser actor-context fixture activated',
  });
  expect(activate.status, JSON.stringify(activate.body)).toBe(200);

  await page.getByRole('button', { name: 'Sign out' }).click();
  const signInButton = page.getByRole('button', { name: 'Sign in / Register' });
  await expect(signInButton).toBeVisible();
  await signInButton.click();
  const form = page.getByRole('form', { name: 'Sign in' });
  await expect(form).toBeVisible();
  await page.getByLabel('Email or username').fill(customerUsername);
  await page.getByLabel('Password').fill(customerPassword);
  const ambiguousLogin = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST'
  );
  await page.getByRole('button', { name: 'Sign in securely' }).click();
  expect((await ambiguousLogin).status()).toBe(409);
  await expect(page.getByRole('group', { name: 'Actor context' })).toBeVisible();
  // The login dropdown is viewport-bounded and scrollable; bring the
  // actor-context section into view, then use its visible styled label.
  const actorContext = page.getByRole('group', { name: 'Actor context' });
  await actorContext.scrollIntoViewIfNeeded();
  await actorContext.locator('label').filter({ hasText: 'Vendor employee' }).click();
  await expect(actorContext.getByRole('radio', { name: 'Vendor employee' })).toBeChecked();

  const vendorLogin = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST'
  );
  await page.getByRole('button', { name: 'Continue in selected workspace' }).click();
  const vendorLoginResponse = await vendorLogin;
  expect(vendorLoginResponse.status()).toBe(200);
  const vendorLoginBody = await vendorLoginResponse.json() as { accessToken: string };
  expect(vendorLoginBody.accessToken).toBeTruthy();

  // Reload in a Vendor route so the page boundary and all navigation/actions
  // initialise from the cookie-backed active Vendor context.
  await page.goto('/vendor/pos');
  await expect(page.getByLabel('Active actor context')).toContainText('Vendor');
  await expect(page.getByRole('button', { name: 'Switch to Customer workspace' })).toBeVisible();

  const customerSwitchResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/context') && response.request().method() === 'POST'
  );
  const customerMeResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/me') && response.request().method() === 'GET'
  );
  await page.getByRole('button', { name: 'Switch to Customer workspace' }).click();
  const [customerSwitch, customerMe] = await Promise.all([customerSwitchResponse, customerMeResponse]);
  expect(customerSwitch.status()).toBe(200);
  // The /auth/me request after the context exchange is the UI permission source.
  await expect(page.getByLabel('Active actor context')).toContainText('Customer');
  expect(customerMe.status()).toBe(200);
  const customerSnapshot = await customerMe.json() as { actorType: string; tenantId: number | null; membershipId: string | null; permissions: string[] };
  expect(customerSnapshot.actorType).toBe('CUSTOMER');
  expect(customerSnapshot.tenantId).toBeNull();
  expect(customerSnapshot.membershipId).toBeNull();
  expect(customerSnapshot.permissions).toEqual(['CUSTOMER']);
  await expect(page).toHaveURL(/\/customer\/dashboard$/);
  await expect(page.getByRole('heading', { name: 'My Dashboard', exact: true })).toBeVisible();
  await page.goto('/vendor/pos');
  await expect(page.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeVisible();
  await expect(page.getByText(/Global Customer identity/)).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Open cashier session' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Switch to Vendor workspace' })).toBeVisible();

  const vendorSwitchResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/context') && response.request().method() === 'POST'
  );
  const vendorMeResponse = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/auth/me') && response.request().method() === 'GET'
  );
  await page.getByRole('button', { name: 'Switch to Vendor workspace' }).click();
  const [vendorSwitch, vendorMe] = await Promise.all([vendorSwitchResponse, vendorMeResponse]);
  expect(vendorSwitch.status()).toBe(200);
  await expect(page.getByLabel('Active actor context')).toContainText('Vendor');
  expect(vendorMe.status()).toBe(200);
  const vendorSnapshot = await vendorMe.json() as { actorType: string; tenantId: number | null; membershipId: string | null; permissions: string[] };
  expect(vendorSnapshot.actorType).toBe('VENDOR');
  expect(vendorSnapshot.tenantId).toBe(tenantId);
  expect(vendorSnapshot.membershipId).toBeTruthy();
  expect(vendorSnapshot.membershipId).not.toBeNull();
  expect(vendorSnapshot.permissions).not.toContain('CUSTOMER');
  expect(vendorSnapshot.permissions.every(permission => !permission.startsWith('PLATFORM_'))).toBe(true);

  // Access with the pre-switch Vendor token must not outlive its rotated family.
  const staleVendor = await apiAs(page, vendorLoginBody.accessToken, '/api/v1/vendor/pos/sessions/active');
  expect([401, 403]).toContain(staleVendor.status);
});

test('Customer: signing out other devices revokes the other browser session and preserves this one', async ({ page, browser }) => {
  const otherContext = await browser.newContext();
  try {
    const otherPage = await otherContext.newPage();
    const currentToken = await signIn(page, demo.customer.username, demo.customer.password);
    const otherToken = await signIn(otherPage, demo.customer.username, demo.customer.password);

    const currentProfile = await apiAs(page, currentToken, '/api/v1/customer/profile');
    const otherProfile = await apiAs(otherPage, otherToken, '/api/v1/customer/profile');
    expect(currentProfile.status).toBe(200);
    expect(otherProfile.status).toBe(200);
    expect(otherProfile.body.id).toBe(currentProfile.body.id);

    await page.goto('/customer/profile');
    await expect(page.getByRole('heading', { name: 'My Profile', level: 1 })).toBeVisible();
    await page.getByRole('button', { name: 'Sign out other devices' }).click();
    const confirmation = page.getByRole('dialog', { name: 'Sign out other sessions?' });
    await expect(confirmation).toBeVisible();
    await confirmation.getByRole('button', { name: 'Confirm sign out' }).click();
    await expect(page.getByRole('status')).toContainText('Other active sessions were signed out. This device remains signed in.');

    // The secondary browser must fail cookie-backed refresh after its family is revoked.
    await otherPage.reload();
    await expect(otherPage.getByRole('button', { name: 'Sign in / Register' })).toBeVisible();

    // The initiating browser's refresh family is deliberately preserved.
    await page.reload();
    await expect(page.getByRole('heading', { name: 'My Profile', level: 1 })).toBeVisible();
    const stillAuthenticated = await apiAs(page, currentToken, '/api/v1/customer/profile');
    expect(stillAuthenticated.status).toBe(200);
  } finally {
    await otherContext.close();
  }
});



test('Vendor Admin and Accountant: invoice register is tenant-scoped and loads through the Finance workspace', async ({ page }) => {
  const today = new Date();
  const to = today.toISOString().slice(0, 10);
  const from = new Date(today.getTime() - 29 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
  const query = new URLSearchParams({ from, to, channel: 'ALL', page: '0', size: '50' }).toString();
  const endpoint = '/api/v1/vendor/invoices?' + query;

  const adminToken = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  await page.goto('/vendor/invoices');
  await expect(page.getByRole('heading', { name: 'Invoice register', level: 2 })).toBeVisible();
  const adminResponse = await apiAs(page, adminToken, endpoint);
  expect(adminResponse.status).toBe(200);
  const forgedTenant = await apiAs(page, adminToken, endpoint + '&tenantId=920001');
  expect(forgedTenant.status).toBe(200);
  expect(adminResponse.body.generatedAt).toEqual(expect.any(String));
  expect(forgedTenant.body.generatedAt).toEqual(expect.any(String));
  expect(forgedTenant.body).toMatchObject({
    ...adminResponse.body,
    generatedAt: expect.any(String)
  });

  await page.getByRole('button', { name: 'Load invoice register' }).click();
  await expect(page.getByText(new RegExp(from))).toBeVisible();
  await expect(page.locator('.report-scope')).toContainText('All channels');
  // The empty state is rendered alongside the table header. Assert the
  // intentional empty-state heading directly instead of a strict-mode union
  // that matches both the heading and the "Invoice" column header.
  await expect(page.getByRole('heading', { name: /No issued invoices in this period/, level: 3 })).toBeVisible();

  await page.getByRole('button', { name: 'Sign out' }).click();
  const accountantToken = await signIn(page, demo.accountant.username, demo.accountant.password);
  await page.goto('/vendor/invoices');
  await expect(page.getByRole('heading', { name: 'Invoice register', level: 2 })).toBeVisible();
  const accountantResponse = await apiAs(page, accountantToken, endpoint);
  expect(accountantResponse.status).toBe(200);
});

test('Public solar guides are directly accessible and linked from the homepage, not the header', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/solar-technology');
  await expect(page.getByRole('heading', { level: 1, name: 'Solar Technology' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);

  await page.getByText('☰ Menu', { exact: true }).click();
  const mobileNavigation = page.getByRole('navigation', { name: 'Main navigation' });
  await expect(mobileNavigation.getByRole('link', { name: 'Solar Technology' })).toHaveCount(0);
  await expect(mobileNavigation.getByRole('link', { name: 'Mounting Guide' })).toHaveCount(0);
  await page.getByText('☰ Menu', { exact: true }).click();

  await page.goto('/');
  const mountingLink = page.getByRole('link', { name: 'Mounting Structures', exact: true });
  await mountingLink.scrollIntoViewIfNeeded();
  await mountingLink.click();
  await expect(page).toHaveURL(/\/mounting-structures$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Mounting Guide' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Ground-mounted arrays' })).toBeVisible();

  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/');
  const desktopNavigation = page.getByRole('navigation', { name: 'Main navigation' });
  await expect(desktopNavigation.getByRole('link', { name: 'Solar Technology' })).toHaveCount(0);
  await expect(desktopNavigation.getByRole('link', { name: 'Mounting Guide' })).toHaveCount(0);
  const technologyLink = page.getByRole('link', { name: 'Read the Technology Guide', exact: true });
  await technologyLink.scrollIntoViewIfNeeded();
  await technologyLink.click();
  await expect(page).toHaveURL(/\/solar-technology$/);
  await expect(page).toHaveTitle('Solar Technology | Saumya Solar');
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(1280);
});

test('Customer dashboard contains no public multi-vendor discovery option', async ({ page }) => {
  await signIn(page, demo.customer.username, demo.customer.password);
  await page.goto('/customer/dashboard');
  await expect(page.getByRole('heading', { name: /Welcome back,/ })).toBeVisible();
  await expect(page.getByRole('link', { name: /Explore .*vendors?/i })).toHaveCount(0);
  await expect(page.locator('a[href="/vendors"]')).toHaveCount(0);

  await page.goto('/vendors');
  await expect(page).toHaveURL(/\/vendors$/);
  await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible();
});

test('About keeps its quote link in the page content on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/about');
  await expect(page.getByRole('heading', { level: 1, name: 'About' })).toBeVisible();
  await page.getByText('☰ Menu', { exact: true }).click();
  const navigation = page.getByRole('navigation', { name: 'Main navigation' });
  await expect(navigation.getByRole('link', { name: 'About' })).toHaveAttribute('aria-current', 'page');
  await expect(navigation.getByRole('link', { name: 'Contact Us' })).toHaveCount(0);
  await expect(navigation.getByRole('link', { name: 'Request a Quote / Survey' })).toHaveCount(0);
  await page.getByText('☰ Menu', { exact: true }).click();
  await page.getByRole('main').getByRole('link', { name: 'Request a Quote / Survey' }).click();
  await expect(page).toHaveURL(/\/request-quote$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Request a Quote / Survey' })).toBeVisible();
  await expect(page.getByLabel('What do you need?')).toHaveValue('Get a Quotation');
  await expect(page.getByRole('region', { name: 'Vendor products' })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test('Saumya Rooftops demo products show their matching stored photos', async ({ page, request }) => {
  const storefront = '/api/v1/marketplace/vendors/saumya-rooftops';
  const products = [
    [910310, 'SS-MC4-PAIR'], [910313, 'SS-CABLE-4SQMM-100M'], [910314, 'SS-DCDB-ACDB-BOARD'],
    [910315, 'SS-GROWATT-INV-5K'], [910316, 'SS-PANEL-580-TOPCON'], [910317, 'SS-ROOF-MOUNTING-STRUCTURE'],
    [910318, 'SS-SOLAR-COMBINER-BOX'],
  ] as const;
  for (const [id, sku] of products) {
    const response = await request.get(storefront + '/products/' + id);
    expect(response.ok()).toBe(true);
    const detail = await response.json();
    expect(detail).toMatchObject({ id, sku, inStock: true, image: { altText: expect.any(String) } });
    expect(detail.image.url).toMatch(new RegExp(storefront + '/products/' + id + '/images/'));
    const photo = await request.get(detail.image.url);
    expect(photo.ok()).toBe(true);
    expect(photo.headers()['content-type']).toContain('image/jpeg');
    expect((await photo.body()).subarray(0, 3)).toEqual(Buffer.from([0xff, 0xd8, 0xff]));
  }

  await page.goto('/vendors/saumya-rooftops/products');
  await page.getByRole('textbox', { name: 'Search products' }).fill('SS-PANEL-580-TOPCON');
  const card = page.getByRole('listitem').filter({ has: page.getByRole('heading', { name: '580 W N-Type TOPCon Monocrystalline Solar Panel' }) });
  await expect(card.getByRole('img', { name: 'Framed monocrystalline solar panel' })).toBeVisible();
  await card.getByRole('button', { name: /View details/ }).click();
  const photo = page.getByRole('dialog').getByRole('img', { name: 'Framed monocrystalline solar panel' });
  await expect.poll(async () => photo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
});

test('Selected storefront exposes all seeded solar packages with compatible parts and live images', async ({ page, request }) => {
  const packageResponse = await request.get('/api/v1/marketplace/vendors/saumya-rooftops/packages');
  expect(packageResponse.status()).toBe(200);
  const packages = await packageResponse.json() as Array<{
    id:number; sku:string; name:string; brand:string; systemType:'ON_GRID'|'OFF_GRID'|'HYBRID';
    batteryIncluded:boolean; systemCapacityKw:number; packagePrice:number; taxRate:number;
    inStock:boolean; image:{url:string;altText:string}|null;
    items:Array<{productId:number;name:string;quantity:number;componentRole:string;
      ratedPowerWatts:number|null;maxPvArrayWatts:number|null;batteryBusVoltageV:number|null;
      nominalCapacityWh:number|null;datasheetUrl:string|null}>;
  }>;
  expect(packages).toHaveLength(30);

  const brands = ['Tata Power Solar','Adani Solar','Waaree','Livguard Solar','Microtek Solar'];
  for (const brand of brands) expect(packages.filter(item => item.brand === brand)).toHaveLength(6);

  const commonRoles = ['PANEL','ACDB','DCDB','DC_CABLE','AC_CABLE','MC4_CONNECTOR',
    'EARTHING_KIT','LIGHTNING_ARRESTER','MOUNTING_STRUCTURE','INSTALLATION_ACCESSORY'];
  const imageUrls = new Set<string>();
  for (const item of packages) {
    expect(item.packagePrice).toBeGreaterThan(0);
    expect(item.taxRate).toBeGreaterThanOrEqual(0);
    expect(item.inStock).toBe(true);
    expect(item.image?.url).toBeTruthy();
    expect(item.image?.altText).toMatch(/solar|module|panel/i);

    const roles = new Set(item.items.map(component => component.componentRole));
    for (const role of commonRoles) expect(roles.has(role), item.sku + ' missing ' + role).toBe(true);
    const panel = item.items.find(component => component.componentRole === 'PANEL');
    expect(panel).toBeTruthy();
    expect(panel!.ratedPowerWatts, item.sku + ' panel wattage is structured').toBeGreaterThan(0);
    expect(panel!.datasheetUrl, item.sku + ' panel manufacturer reference is present').toMatch(/^https:\/\//i);
    const arrayWatts = panel!.ratedPowerWatts! * panel!.quantity;
    expect(arrayWatts).toBeGreaterThanOrEqual(item.systemCapacityKw * 900);
    expect(arrayWatts).toBeLessThanOrEqual(item.systemCapacityKw * 1150);

    const inverterRole = item.systemType === 'ON_GRID' ? 'ON_GRID_INVERTER'
      : item.systemType === 'OFF_GRID' ? 'OFF_GRID_PCU' : 'HYBRID_INVERTER';
    const inverter = item.items.find(component => component.componentRole === inverterRole);
    expect(inverter, item.sku + ' must use its matching inverter type').toBeTruthy();
    expect(inverter!.ratedPowerWatts, item.sku + ' inverter AC rating is structured').toBeGreaterThan(0);
    expect(inverter!.maxPvArrayWatts, item.sku + ' inverter PV ceiling is structured').toBeGreaterThanOrEqual(arrayWatts);
    expect(inverter!.datasheetUrl, item.sku + ' inverter manufacturer reference is present').toMatch(/^https:\/\//i);
    expect(inverter!.ratedPowerWatts!).toBeGreaterThanOrEqual(item.systemCapacityKw * 900);
    expect(inverter!.ratedPowerWatts!).toBeLessThanOrEqual(item.systemCapacityKw * 1200);

    const battery = item.items.find(component => component.componentRole === 'BATTERY');
    if (item.systemType === 'ON_GRID') {
      expect(item.batteryIncluded).toBe(false);
      expect(battery).toBeUndefined();
    } else {
      expect(item.batteryIncluded).toBe(true);
      expect(battery).toBeTruthy();
      expect(battery!.batteryBusVoltageV).toBe(inverter!.batteryBusVoltageV);
      expect(battery!.nominalCapacityWh).toBeGreaterThan(0);
      expect(battery!.datasheetUrl).toMatch(/^https:\/\//i);
      expect(inverter!.batteryBusVoltageV).toBe(48);
      expect(battery!.quantity).toBe(item.systemCapacityKw <= 3.5 ? 2 : 3);
    }

    const url = item.image!.url;
    if (!imageUrls.has(url)) {
      imageUrls.add(url);
      const imageResponse = await request.get(url);
      expect(imageResponse.status(), item.sku + ' image should be served').toBe(200);
      expect(imageResponse.headers()['content-type']).toContain('image/jpeg');
      expect((await imageResponse.body()).subarray(0,3)).toEqual(Buffer.from([0xff,0xd8,0xff]));
    }
  }
  expect(imageUrls.size).toBe(5);

  await page.goto('/vendors/saumya-rooftops/solar-packages');
  await expect(page.getByRole('heading', {name:'Solar packages',level:1})).toBeVisible();
  const cards = page.locator('li.solar-package-card');
  await expect(cards).toHaveCount(30);
  const waareePackage = cards.filter({hasText:'Waaree 3 kW ON-GRID Solar Package'});
  await expect(waareePackage).toHaveCount(1);
  await expect(waareePackage.getByRole('img')).toBeVisible();
  await expect(waareePackage.getByRole('heading', {name:'Waaree 3 kW ON-GRID Solar Package'})).toBeVisible();
  await expect(waareePackage.getByRole('link', {name:'View details'})).toBeVisible();
  await expect(waareePackage.locator('details, summary, .solar-package-specs')).toHaveCount(0);
  await expect(waareePackage.getByRole('link', {name:/Ask this vendor about/})).toHaveCount(0);

  await waareePackage.getByRole('link', {name:'View details'}).click();
  await expect(page).toHaveURL(/\/vendors\/saumya-rooftops\/solar-packages\/[0-9]+$/);
  const waareeDetails = page.getByRole('region', {name:'Solar package details'});
  await expect(waareeDetails.getByRole('heading', {name:'Waaree 3 kW ON-GRID Solar Package'})).toBeVisible();
  await waareeDetails.getByRole('tab', { name: 'Engineering details' }).click();
  await expect(waareeDetails.getByRole('tabpanel')).toContainText('PV array');
  await expect(waareeDetails.getByRole('img')).toBeVisible();
  const packageEnquiry = waareeDetails.getByRole('link', {name:/Ask this vendor about/});
  await expect(packageEnquiry).toBeVisible();
  await packageEnquiry.click();
  await expect(page.getByRole('heading', {name:'Ask about Waaree 3 kW ON-GRID Solar Package'})).toBeVisible();
  await expect(page.getByText(/Package reference: SOL-WAAREE-3KW-ON/)).toBeVisible();
});



test('Customer: buys On-Grid and Off-Grid solar packages through details, cart and reserved checkout', async ({ page, request }) => {
  const token = await signIn(page, demo.customer.username, demo.customer.password);
  const existingCart = await apiAs(page, token, '/api/v1/customer/cart');
  expect(existingCart.status).toBe(200);
  for (const line of existingCart.body.items ?? []) {
    const removed = await apiAs(page, token, `/api/v1/customer/cart/items/${line.productId}`, 'DELETE');
    expect(removed.status).toBe(200);
  }
  for (const line of existingCart.body.packages ?? []) {
    const removed = await apiAs(page, token, `/api/v1/customer/cart/packages/${line.packageId}`, 'DELETE');
    expect(removed.status).toBe(200);
  }

  const packageResponse = await request.get('/api/v1/marketplace/vendors/saumya-rooftops/packages');
  expect(packageResponse.status()).toBe(200);
  const packages = await packageResponse.json() as Array<{id:number;name:string;sku:string;systemType:string;inStock:boolean}>;
  const onGrid = packages.find(item => item.systemType === 'ON_GRID' && item.inStock);
  const offGrid = packages.find(item => item.systemType === 'OFF_GRID' && item.inStock);
  expect(onGrid, 'selected vendor publishes an available On-Grid package').toBeTruthy();
  expect(offGrid, 'selected vendor publishes an available Off-Grid package').toBeTruthy();

  await page.goto('/vendors/saumya-rooftops/solar-packages');
  const navigationOrigin = await page.evaluate(() => performance.timeOrigin);
  const onGridCard = page.locator('li.solar-package-card').filter({hasText:onGrid!.name});
  await expect(onGridCard).toBeVisible();
  await onGridCard.getByRole('link',{name:'View details'}).click();
  await expect(page).toHaveURL(new RegExp(`/vendors/saumya-rooftops/solar-packages/${onGrid!.id}$`));
  expect(await page.evaluate(() => performance.timeOrigin)).toBe(navigationOrigin);
  const onGridDetails = page.getByRole('region',{name:'Solar package details'});
  await expect(onGridDetails.getByRole('heading',{name:onGrid!.name})).toBeVisible();
  await expect(onGridDetails.getByText('On-Grid', { exact: true })).toBeVisible();

  const addOnGridPromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/packages')&&response.request().method()==='POST');
  await onGridDetails.getByRole('button',{name:'Add to Cart'}).click();
  const addOnGrid=await addOnGridPromise;
  expect(addOnGrid.status()).toBe(200);
  const onGridCart=await addOnGrid.json() as {packages:Array<{packageId:number;quantity:number;systemType:string}>};
  expect(onGridCart.packages.some(line=>line.packageId===onGrid!.id&&line.quantity===1&&line.systemType==='ON_GRID')).toBe(true);

  await page.getByRole('link',{name:'View Cart'}).click();
  expect(await page.evaluate(() => performance.timeOrigin)).toBe(navigationOrigin);
  const cart=page.getByRole('region',{name:'Customer cart'});
  await expect(cart.getByText('Solar Package · ON_GRID')).toBeVisible();
  await expect(cart.getByRole('heading',{name:onGrid!.name})).toBeVisible();

  const updatePackagePromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/packages')&&response.request().method()==='POST');
  await cart.getByRole('button',{name:'Increase package quantity'}).click();
  const updatePackage=await updatePackagePromise;
  expect(updatePackage.status()).toBe(200);
  const updatedCart=await updatePackage.json() as {packages:Array<{packageId:number;quantity:number}>};
  expect(updatedCart.packages.find(line=>line.packageId===onGrid!.id)?.quantity).toBe(2);
  await expect(cart.getByRole('spinbutton',{name:'Package quantity'})).toHaveValue('2');
  await expect(cart.getByText(/2 items/)).toBeVisible();

  await page.goto('/vendors/saumya-rooftops/solar-packages');
  const offGridCard=page.locator('li.solar-package-card').filter({hasText:offGrid!.name});
  await expect(offGridCard).toBeVisible();
  await offGridCard.getByRole('link',{name:'View details'}).click();
  await expect(page).toHaveURL(new RegExp(`/vendors/saumya-rooftops/solar-packages/${offGrid!.id}$`));
  const offGridDetails=page.getByRole('region',{name:'Solar package details'});
  await expect(offGridDetails.getByRole('heading',{name:offGrid!.name})).toBeVisible();
  await expect(offGridDetails.getByText('Off-Grid', { exact: true })).toBeVisible();

  const buyOffGridPromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/packages')&&response.request().method()==='POST');
  await offGridDetails.getByRole('button',{name:'Buy Now'}).click();
  expect((await buyOffGridPromise).status()).toBe(200);
  await expect(page).toHaveURL(/\/customer\/reserved-cart$/);

  const draftsRegion=page.getByRole('region',{name:'Reserved online drafts'});
  await expect(page.getByRole('heading',{name:'Checkout',level:1})).toBeVisible();
  const createDraftPromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/checkout/drafts')&&response.request().method()==='POST');
  await draftsRegion.getByRole('button',{name:'Continue to payment'}).click();
  const draftResponse=await createDraftPromise;
  expect(draftResponse.status()).toBe(200);
  const draft=await draftResponse.json() as {id:string;packages:Array<{packageId:number;name:string;quantity:number;systemType:string}>};
  expect(draft.packages.some(line=>line.packageId===onGrid!.id&&line.quantity===2&&line.systemType==='ON_GRID')).toBe(true);
  expect(draft.packages.some(line=>line.packageId===offGrid!.id&&line.quantity===1&&line.systemType==='OFF_GRID')).toBe(true);
  const draftRegion=draftsRegion.getByRole('region',{name:`Draft ${draft.id}`});
  await expect(draftRegion.getByText(new RegExp(onGrid!.name))).toBeVisible();
  await expect(draftRegion.getByText(new RegExp(offGrid!.name))).toBeVisible();

  await draftRegion.getByText('Cancel this order',{exact:true}).click();
  await draftRegion.getByLabel('Cancellation reason').fill('E2E release of package reservation');
  const cancelDraftPromise=page.waitForResponse(response =>
    response.url().endsWith(`/api/v1/customer/checkout/drafts/${draft.id}/cancel`)&&response.request().method()==='POST');
  await draftRegion.getByRole('button',{name:'Cancel order'}).click();
  expect((await cancelDraftPromise).status()).toBe(200);

  const freshCart=await apiAs(page,token,'/api/v1/customer/cart');
  for(const line of freshCart.body.packages??[]){
    const removed=await apiAs(page,token,`/api/v1/customer/cart/packages/${line.packageId}`,'DELETE');
    expect(removed.status).toBe(200);
  }
});


test('Customer: product details Add to Cart and Buy Now use the shared product checkout flow', async ({ page }) => {
  const token=await signIn(page,demo.customer.username,demo.customer.password);
  // A failed earlier Playwright attempt can leave an owned online reservation
  // behind; clear active unpaid drafts so retries begin at the Cart/Address step.
  const existingDrafts=await apiAs(page,token,'/api/v1/customer/checkout/drafts');
  expect(existingDrafts.status).toBe(200);
  for(const draft of existingDrafts.body as Array<{id:string;status:string;expired:boolean}>){
    if(draft.status==='DRAFT'&&!draft.expired){
      const cancelled=await apiAs(page,token,'/api/v1/customer/checkout/drafts/'+draft.id+'/cancel','POST',
        {reason:'E2E cleanup of a previous retry reservation'});
      expect(cancelled.status).toBe(200);
    }
  }
  const existingCart=await apiAs(page,token,'/api/v1/customer/cart');
  expect(existingCart.status).toBe(200);
  for(const line of existingCart.body.items??[]){
    const removed=await apiAs(page,token,`/api/v1/customer/cart/items/${line.productId}`,'DELETE');
    expect(removed.status).toBe(200);
  }
  for(const line of existingCart.body.packages??[]){
    const removed=await apiAs(page,token,`/api/v1/customer/cart/packages/${line.packageId}`,'DELETE');
    expect(removed.status).toBe(200);
  }

  await page.goto('/vendors/saumya-rooftops/products');
  const catalogue=page.getByRole('region',{name:'Vendor products'});
  await expect(catalogue.getByText(/products found/)).toBeVisible();
  const cards=catalogue.locator('ul.product-grid > li.product-card');
  // The result-count status can become visible just before React commits the
  // returned product array to the grid. Wait for a rendered card before
  // inspecting stock or selecting the detail flow target.
  await expect(cards.first(), 'catalogue product cards should render after loading completes').toBeVisible();
  let chosen=-1;
  for(let index=0;index<await cards.count();index++){
    const card=cards.nth(index), status=await card.innerText();
    if(/In stock/.test(status)&&!/Out of stock/.test(status)&&await card.getByRole('button',{name:'View details'}).count()){
      chosen=index;break;
    }
  }
  expect(chosen).toBeGreaterThanOrEqual(0);
  const card=cards.nth(chosen);
  const name=(await card.getByRole('heading',{level:3}).textContent())?.trim()??'';
  const navigationOrigin=await page.evaluate(()=>performance.timeOrigin);
  await card.getByRole('button',{name:'View details'}).click();
  const details=page.getByRole('dialog');
  await expect(details.getByRole('heading',{name}).first()).toBeVisible();
  expect(await page.evaluate(()=>performance.timeOrigin)).toBe(navigationOrigin);

  const addProductPromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/items')&&response.request().method()==='POST');
  await details.getByRole('button',{name:'Add to Cart'}).click();
  expect((await addProductPromise).status()).toBe(200);
  await page.getByRole('link',{name:'View Cart'}).click();
  const cart=page.getByRole('region',{name:'Customer cart'});
  await expect(cart.getByRole('heading',{name})).toBeVisible();
  expect(await page.evaluate(()=>performance.timeOrigin)).toBe(navigationOrigin);

  await cart.getByRole('button',{name:'Continue to address'}).click();
  await expect(page.getByLabel('Delivery address')).toBeVisible();
  await expect(page).toHaveURL(/\/customer\/reserved-cart$/);

  await page.goto('/vendors/saumya-rooftops/products');
  const buyCard=page.locator('ul.product-grid > li.product-card').filter({hasText:name});
  await expect(buyCard).toBeVisible();
  await buyCard.getByRole('button',{name:'View details'}).click();
  const buyDetails=page.getByRole('dialog');
  const buyNowPromise=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/cart/items')&&response.request().method()==='POST');
  await buyDetails.getByRole('button',{name:'Buy Now'}).click();
  expect((await buyNowPromise).status()).toBe(200);
  await expect(page).toHaveURL(/\/customer\/reserved-cart$/);

  const drafts=page.getByRole('region',{name:'Reserved online drafts'});
  const createDraft=page.waitForResponse(response =>
    response.url().endsWith('/api/v1/customer/checkout/drafts')&&response.request().method()==='POST');
  await drafts.getByRole('button',{name:'Continue to payment'}).click();
  const draftResponse=await createDraft;
  expect(draftResponse.status()).toBe(200);
  const draft=await draftResponse.json() as {id:string;items:Array<{name:string;quantity:number}>};
  expect(draft.items.some(line=>line.name===name&&line.quantity===1)).toBe(true);
  const payment=page.getByRole('button',{name:'Pay with UPI'});
  await expect(payment).toBeVisible();
  await expect(drafts).toContainText(
    'System simulation — this updates your order and vendor records, but no real funds are collected.'
  );
  await payment.click();
  const confirmation=page.getByRole('region',{name:'Order confirmation'});
  await expect(confirmation.getByRole('heading',{name:'Order confirmed'})).toBeVisible();
  await expect(confirmation).toContainText(draft.id);
  await page.reload();
  await expect(confirmation.getByRole('heading',{name:'Order confirmed'})).toBeVisible();

  const freshCart=await apiAs(page,token,'/api/v1/customer/cart');
  for(const line of freshCart.body.items??[]){
    const removed=await apiAs(page,token,`/api/v1/customer/cart/items/${line.productId}`,'DELETE');
    expect(removed.status).toBe(200);
  }
});

