import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import Shell from './Shell';

const { mockUseSession } = vi.hoisted(() => ({ mockUseSession: vi.fn() }));
vi.mock('./session', () => ({ useSession: mockUseSession, signOut: vi.fn() }));

const posPermissions = [
  'POS_VIEW', 'POS_SESSION_OPEN', 'POS_SALE_CREATE', 'POS_REPORT_VIEW',
  'POS_RECEIPT_VIEW', 'POS_RETURN_VIEW', 'POS_REFUND_VIEW',
  'PRODUCT_VIEW', 'INVENTORY_VIEW', 'INVENTORY_RECEIVE',
  'POS_SHIFT_VARIANCE_APPROVE', 'POS_TENDER_MANUAL_VERIFY',
  'TENANT_PROFILE_VIEW', 'POS_CASHIER_REPORT_VIEW',
];

beforeEach(() => {
  mockUseSession.mockReturnValue({status:'anonymous',loading:false,refreshing:false,account:null,error:null});
});
afterEach(() => { cleanup(); window.history.replaceState({}, '', '/'); });

function grantPermissions(permissions: string[]) {
  const actorType = permissions.includes('CUSTOMER') ? 'CUSTOMER' : permissions.some(p=>p.startsWith('PLATFORM_')) ? 'PLATFORM' : 'VENDOR';
  const tenantId = actorType === 'VENDOR' ? 1 : null;
  const branchId = actorType === 'VENDOR' ? 10 : null;
  const membershipId=actorType==='VENDOR'?String(tenantId)+':test-user':null;
  mockUseSession.mockReturnValue({status:'authenticated',loading:false,refreshing:false,
    account:{username:'test-user',tenantId,branchId,membershipId,permissions,actorType,availableActorTypes:[actorType]},error:null});
}

it('renders route-based links, active state and navigable breadcrumbs', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><section><h2>Manage product catalogue</h2></section></Shell>);
  await waitFor(() => expect(screen.getByRole('link', { name: 'Manage Products' })).toBeTruthy());
  expect(screen.getByRole('link', { name: 'Manage Products' }).getAttribute('href')).toBe('/vendor/pos/products');
  expect(screen.getByRole('link', { name: 'Manage Products' }).getAttribute('aria-current')).toBe('page');
  expect(within(screen.getByRole('navigation', { name: 'Breadcrumb' })).getByText('Catalogue & Inventory')).toBeTruthy();
  expect(screen.queryByRole('navigation', { name: 'Workspace tabs' })).toBeNull();
});

it('shows a vendor staff sign-in prompt instead of Access denied for anonymous POS visitors', async () => {
  window.history.replaceState({}, '', '/vendor/pos');
  mockUseSession.mockReturnValue({status:'anonymous',loading:false,refreshing:false,account:null,error:null});
  render(<Shell mode="pos">{null}</Shell>);

  expect(await screen.findByRole('heading', { name: 'Sign in to Store POS' })).toBeTruthy();
  expect(screen.getByText(/Vendor Admins and Vendor Employees/)).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Sign in' })).toBeTruthy();
  expect(screen.queryByRole('form', { name: 'Vendor sign in' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
  expect(screen.getByRole('form', { name: 'Vendor sign in' })).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Sign in securely' })).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
});

it('renders the customer login form on a signed-out purchase association link', () => {
  window.history.replaceState({}, '', '/customer/associate#approval-code');
  render(<Shell mode="online"><form aria-label="Sign in" /></Shell>);

  expect(screen.getByRole('heading', { name: 'Sign in to link your in-store purchase' })).toBeTruthy();
  expect(screen.getByRole('form', { name: 'Sign in' })).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
});

it('explains how a signed-in Customer enters the separate Vendor POS context', async () => {
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="pos"><section><h2>Protected POS content</h2></section></Shell>);

  expect(await screen.findByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeTruthy();
  expect(screen.getByText(/Global Customer identity/)).toBeTruthy();
  expect(screen.getByText(/named Vendor Admin or Vendor Employee account/)).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
  expect(screen.queryByText('Protected POS content')).toBeNull();
});

it('requires an active tenant membership even when the actor type says Vendor', () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  mockUseSession.mockReturnValue({
    status: 'authenticated',
    loading: false,
    refreshing: false,
    account: {
      username: 'orphaned-vendor',
      tenantId: null,
      branchId: null,
      membershipId: null,
      permissions: posPermissions,
      actorType: 'VENDOR',
      availableActorTypes: ['VENDOR'],
    },
    error: null,
  });
  render(<Shell mode="pos"><section><h2>Protected POS content</h2></section></Shell>);
  expect(screen.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeTruthy();
  expect(screen.getByText(/does not include an active tenant membership/)).toBeTruthy();
  expect(screen.queryByText('Protected POS content')).toBeNull();
});

it('keeps POS navigation in the sidebar without a duplicate top navigation link', async () => {
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><section><h2>Vendor workspace</h2></section></Shell>);
  expect(screen.queryByRole('navigation', { name: 'Main navigation' })).toBeNull();
  const sections=within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  expect(sections.getByRole('link', { name: 'Cashier Session' }).getAttribute('href')).toBe('/vendor/pos');
});
it('shows procurement destinations only to vendor actors with supplier or purchase-order grants', async () => {
  window.history.replaceState({}, '', '/vendor/pos/suppliers');
  grantPermissions(['SUPPLIER_VIEW', 'PURCHASE_ORDER_VIEW']);
  render(<Shell mode="pos"><section><h2>Supplier directory</h2></section></Shell>);

  const sections = within(await screen.findByRole('navigation', { name: 'Workspace sections' }));
  const procurement = sections.getByRole('button', { name: /Procurement/ });
  expect(procurement.getAttribute('aria-expanded')).toBe('true');
  expect(sections.getByRole('link', { name: 'Suppliers' }).getAttribute('href')).toBe('/vendor/pos/suppliers');
  expect(sections.getByRole('link', { name: 'Purchase Orders' }).getAttribute('href')).toBe('/vendor/pos/purchase-orders');
});

it('does not expose procurement destinations to a vendor actor without procurement grants', async () => {
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(['POS_VIEW']);
  render(<Shell mode="pos"><section><h2>Cashier session</h2></section></Shell>);

  const sections = within(await screen.findByRole('navigation', { name: 'Workspace sections' }));
  expect(sections.queryByRole('link', { name: 'Suppliers' })).toBeNull();
  expect(sections.queryByRole('link', { name: 'Purchase Orders' })).toBeNull();
});

it('shows authenticated vendor and branch labels in the POS workspace bar',async()=>{
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(posPermissions);
  mockUseSession.mockReturnValue({status:'authenticated',loading:false,refreshing:false,
    account:{username:'test-user',tenantId:1,branchId:10,membershipId:'1:test-user',permissions:posPermissions,
      actorType:'VENDOR',availableActorTypes:['VENDOR'],vendorName:'Helio Rural Energy',branchName:'North Depot'},error:null});
  const {container}=render(<Shell mode="pos"><section><h2>Vendor workspace</h2></section></Shell>);
  const bar=container.querySelector('.workspace-bar')!;
  expect(bar.textContent).toContain('Helio Rural Energy');
  expect(bar.textContent).toContain('North Depot');
  expect(bar.textContent).not.toContain('Saumya Solar Energy');
});

it('blocks direct navigation to a POS page without its exact permission', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  grantPermissions(['POS_VIEW']);
  render(<Shell mode="pos"><section><h2>Protected product catalogue</h2></section></Shell>);
  await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('Access denied'));
  expect(screen.queryByText('Protected product catalogue')).toBeNull();
  const links=within(screen.getByRole('navigation',{name:'Workspace sections'}));
  expect(links.getByRole('link',{name:/Cashier Session/})).toBeTruthy();
  expect(links.queryByRole('link',{name:'Manage Products'})).toBeNull();
  expect(links.queryByRole('link',{name:'Solar Packages & Images'})).toBeNull();
});

it('shows Cart and My Dashboard shortcuts on the customer homepage with their existing routes', () => {
  window.history.replaceState({}, '', '/');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Solar home</h2></section></Shell>);

  const shortcuts = within(screen.getByRole('navigation', { name: 'Customer shortcuts' }));
  const cart = shortcuts.getByRole('link', { name: 'Cart' });
  const dashboard = shortcuts.getByRole('link', { name: 'My Dashboard' });
  expect(cart.getAttribute('href')).toBe('/customer/cart');
  expect(dashboard.getAttribute('href')).toBe('/customer/dashboard');
  expect(cart.className).toContain('customer-header-action-cart');
  expect(dashboard.className).toContain('customer-header-action-dashboard');
  expect(shortcuts.getAllByRole('link')).toHaveLength(2);
});

it('keeps the selected public storefront available without a customer login', async () => {
  window.history.replaceState({}, '', '/vendors/solar-partner/products');
  mockUseSession.mockReturnValue({status:'anonymous',loading:false,refreshing:false,account:null,error:null});
  render(<Shell mode="online"><section><h2>Public storefront content</h2></section></Shell>);
  expect(await screen.findByText('Public storefront content')).toBeTruthy();
});

it('keeps public discovery breadcrumbs aligned with the route without exposing customer navigation', async () => {
  window.history.replaceState({}, '', '/vendors/solar-partner/products');
  mockUseSession.mockReturnValue({status:'anonymous',loading:false,refreshing:false,account:null,error:null});
  render(<Shell mode="online"><section><h2>Public storefront content</h2></section></Shell>);
  expect(await screen.findByText('Public storefront content')).toBeTruthy();
  const breadcrumbs = within(screen.getByRole('navigation', { name: 'Breadcrumb' }));
  expect(breadcrumbs.getByRole('link', { name: 'Home' }).getAttribute('href')).toBe('/');
  expect(breadcrumbs.queryByRole('link', { name: 'Catalogue' })).toBeNull();
  expect(breadcrumbs.queryByText('Solar Products')).toBeNull();
  expect(screen.queryByRole('link', { name: 'Solar Products' })).toBeNull();
  expect(screen.queryByRole('button', { name: /Catalogue/ })).toBeNull();
  expect(screen.queryByRole('link', { name: 'Cart' })).toBeNull();
  expect(screen.getByRole('heading', { name: 'Solar Products', level: 1 })).toBeTruthy();
});

it('fails closed while permissions are loading and after an unresolved permission error', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  mockUseSession.mockReturnValue({status:'loading',loading:true,refreshing:true,account:null,error:null});
  const view = render(<Shell mode="pos"><section><h2>Protected product content</h2></section></Shell>);
  expect(screen.getByRole('status').textContent).toContain('Checking your workspace access');
  expect(screen.queryByText('Protected product content')).toBeNull();
  expect(screen.queryByRole('link', { name: 'Manage Products' })).toBeNull();
  mockUseSession.mockReturnValue({status:'error',loading:false,refreshing:false,account:null,error:new Error('Session endpoint unavailable')});
  view.rerender(<Shell mode="pos"><section><h2>Protected product content</h2></section></Shell>);
  expect(screen.getByRole('alert').textContent).toContain('Access denied');
  expect(screen.queryByText('Protected product content')).toBeNull();
  expect(screen.queryByRole('link', { name: 'Manage Products' })).toBeNull();
});

it('keeps public marketplace discovery visible while session restoration is pending',()=>{
  window.history.replaceState({}, '', '/vendors/solar-partner/products');
  mockUseSession.mockReturnValue({status:'loading',loading:true,refreshing:true,account:null,error:null});
  render(<Shell mode="online"><section><h2>Public discovery while restoring session</h2></section></Shell>);
  expect(screen.getByText('Public discovery while restoring session')).toBeTruthy();
  expect(screen.queryByRole('link',{name:'Cart'})).toBeNull();
});

it('preserves mounted page state when the mobile navigation is opened and closed', () => {
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><label>Draft note<input aria-label="Draft note" defaultValue="unsaved value" /></label></Shell>);
  const field = screen.getByRole('textbox', { name: 'Draft note' });
  fireEvent.change(field, { target: { value: 'changed but not saved' } });
  const toggle = screen.getByRole('button', { name: 'Open workspace menu' });
  fireEvent.click(toggle);
  fireEvent.click(screen.getByRole('button', { name: 'Close workspace navigation' }));
  expect(screen.getByRole('textbox', { name: 'Draft note' })).toBe(field);
  expect((screen.getByRole('textbox', { name: 'Draft note' }) as HTMLInputElement).value).toBe('changed but not saved');
});

it('removes vendor navigation immediately when the active actor changes to CUSTOMER', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  grantPermissions(posPermissions);
  const view = render(<Shell mode="pos"><section><h2>Vendor-only product area</h2></section></Shell>);
  expect(await screen.findByRole('link', { name: 'Manage Products' })).toBeTruthy();
  grantPermissions(['CUSTOMER']);
  view.rerender(<Shell mode="pos"><section><h2>Vendor-only product area</h2></section></Shell>);
  expect(screen.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeTruthy();
  expect(screen.queryByRole('link', { name: 'Manage Products' })).toBeNull();
  expect(screen.queryByText('Vendor-only product area')).toBeNull();
});

it('updates the URL and selected workspace using sidebar navigation', async () => {
  window.history.replaceState({}, '', '/shop');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Marketplace page</h2></section></Shell>);
  const workspace=within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  expect(workspace.getByRole('button', { name: 'Cart' }).getAttribute('aria-expanded')).toBe('true');
  expect(workspace.getByRole('link', { name: 'Cart' })).toBeTruthy();
  fireEvent.click(workspace.getByRole('link', { name: 'Cart' }));
  await waitFor(() => expect(within(screen.getByRole('navigation', { name: 'Workspace sections' })).getByRole('link', { name: 'Cart' }).getAttribute('aria-current')).toBe('page'));
  expect(window.location.pathname).toBe('/customer/cart');
  expect(within(screen.getByRole('navigation', { name: 'Workspace sections' })).getByRole('link', { name: 'Cart' }).getAttribute('aria-current')).toBe('page');
});


it('allows a vendor employee with a narrow page grant to enter without POS_VIEW', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products');
  grantPermissions(['PRODUCT_VIEW']);
  render(<Shell mode="pos"><section><h2>Product catalogue access</h2></section></Shell>);
  await waitFor(() => expect(screen.getByText('Product catalogue access')).toBeTruthy());
  expect(screen.queryByRole('alert')).toBeNull();
});


it('opens the active sidebar group and allows another group to collapse it',async()=>{
  window.history.replaceState({}, '', '/vendor/pos/products');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><section><h2>Manage products</h2></section></Shell>);
  const nav=within(screen.getByRole('navigation',{name:'Workspace sections'}));
  const current=nav.getByRole('button',{name:/Catalogue & Inventory/});
  const pos=nav.getByRole('button',{name:/POS/});
  await waitFor(()=>expect(current.getAttribute('aria-expanded')).toBe('true'));
  expect(pos.getAttribute('aria-expanded')).toBe('false');
  fireEvent.click(pos);
  expect(pos.getAttribute('aria-expanded')).toBe('true');
  expect(current.getAttribute('aria-expanded')).toBe('false');
});
it('keeps the parent navigation item active for nested direct routes and refresh URLs', async () => {
  window.history.replaceState({}, '', '/vendor/pos/products/SKU-204/details?tab=stock');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><section><h2>Nested product details</h2></section></Shell>);
  const current = await screen.findByRole('link', { name: 'Manage Products' });
  expect(current.getAttribute('aria-current')).toBe('page');
  expect(screen.getByText('Current section')).toBeTruthy();
  expect(screen.getByText('Current page')).toBeTruthy();
  const breadcrumbs = within(screen.getByRole('navigation', { name: 'Breadcrumb' }));
  expect(breadcrumbs.getByText('Store POS')).toBeTruthy();
  expect(breadcrumbs.getByRole('link', { name: 'Catalogue & Inventory' }).getAttribute('href')).toBe('/vendor/pos/categories');
  expect(breadcrumbs.getByText('Manage Products').closest('li')?.getAttribute('aria-current')).toBe('page');
});

it('moves focus into the mobile drawer, traps tab navigation and restores focus on Escape', async () => {
  window.history.replaceState({}, '', '/vendors/solar-partner/products');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Selected storefront content</h2></section></Shell>);
  const toggle = screen.getByRole('button', { name: 'Open workspace menu' });
  fireEvent.click(toggle);
  const close = screen.getByRole('button', { name: 'Close workspace navigation' });
  expect(screen.getByRole('dialog', { name: 'Workspace menu' }).getAttribute('aria-modal')).toBe('true');
  expect(close.getAttribute('aria-expanded')).toBeNull();
  expect(toggle.getAttribute('aria-expanded')).toBe('true');
  expect(document.activeElement).toBe(close);

  fireEvent.keyDown(document, { key: 'Tab', shiftKey: true });
  const nav=screen.getByRole('navigation', { name: 'Workspace sections' });
  const focusable=Array.from(nav.querySelectorAll<HTMLElement>('a[href], button:not([disabled])'))
    .filter(element=>!element.closest('[hidden], [aria-hidden="true"]'));
  expect(document.activeElement).toBe(focusable[focusable.length - 1]);
  fireEvent.keyDown(document, { key: 'Tab' });
  expect(document.activeElement).toBe(close);

  fireEvent.keyDown(document, { key: 'Escape' });
  expect(toggle.getAttribute('aria-expanded')).toBe('false');
  expect(document.activeElement).toBe(toggle);
  expect(screen.getByText('Selected storefront content')).toBeTruthy();
});

it('keeps customer catalogue discovery in the header instead of duplicating it in the sidebar', async () => {
  window.history.replaceState({}, '', '/customer/installations');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Customer installations</h2></section></Shell>);

  const sidebar = within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  await sidebar.findByRole('link', { name: 'My Quotations' });
  expect(sidebar.queryByRole('link', { name: 'Solar Products' })).toBeNull();
  expect(sidebar.queryByRole('button', { name: /Catalogue/ })).toBeNull();
  expect(sidebar.getByRole('link', { name: 'My Installations' })).toBeTruthy();
  expect(sidebar.getByRole('link', { name: 'My Warranties' })).toBeTruthy();
  expect(sidebar.getByRole('link', { name: 'My Quotations' })).toBeTruthy();

  screen.getByText('☰ Menu').closest('details')!.open = true;
  expect(within(screen.getByRole('navigation', { name: 'Main navigation' }))
    .getByRole('link', { name: 'Products' })).toBeTruthy();
});

it('keeps the shared customer shell stable and suppresses scroll when moving from installations to quotations', async () => {
  window.history.replaceState({}, '', '/customer/installations');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Customer account content</h2></section></Shell>);

  const quotationLink = await screen.findByRole('link', { name: 'My Quotations' });
  const header = screen.getByRole('banner');
  const main = screen.getByRole('main');
  const focus = vi.spyOn(HTMLElement.prototype, 'focus');
  fireEvent.click(quotationLink);

  await waitFor(() => expect(window.location.pathname).toBe('/customer/quotations'));
  expect(screen.getByRole('heading', { name: 'My Quotations', level: 1 })).toBeTruthy();
  expect(screen.getByRole('banner')).toBe(header);
  expect(screen.getByRole('main')).toBe(main);
  expect(document.activeElement).toBe(main);
  expect(focus).toHaveBeenLastCalledWith({ preventScroll: true });
});

it('closes the mobile drawer after navigation and focuses the destination content', async () => {
  window.history.replaceState({}, '', '/shop');
  grantPermissions(['CUSTOMER']);
  render(<Shell mode="online"><section><h2>Marketplace content remains mounted</h2></section></Shell>);
  const toggle = screen.getByRole('button', { name: 'Open workspace menu' });
  fireEvent.click(toggle);
  const workspace=within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  expect(workspace.getByRole('button', { name: 'Cart' }).getAttribute('aria-expanded')).toBe('true');
  fireEvent.click(workspace.getByRole('link', { name: 'Cart' }));
  await waitFor(() => expect(window.location.pathname).toBe('/customer/cart'));
  expect(screen.getByRole('button', { name: 'Open workspace menu' }).getAttribute('aria-expanded')).toBe('false');
  expect(document.activeElement).toBe(document.getElementById('main-content'));
  expect(screen.getByText('Marketplace content remains mounted')).toBeTruthy();
});

it('keeps platform and vendor/customer navigation actor contexts separate', async () => {
  window.history.replaceState({}, '', '/vendor/pos');
  grantPermissions(['PLATFORM_ANALYTICS_VIEW']);
  render(<Shell mode="pos"><section><h2>Platform must not enter POS</h2></section></Shell>);
  await waitFor(() => expect(screen.getByRole('heading', { name: 'Vendor workspace sign-in required' })).toBeTruthy());
  expect(screen.queryByRole('link', { name: 'Cashier Session' })).toBeNull();
});

it('does not mark a default first menu item active for an unknown deep link', async () => {
  window.history.replaceState({}, '', '/vendor/pos/not-a-route');
  grantPermissions(posPermissions);
  render(<Shell mode="pos"><section><h2>Unknown route content</h2></section></Shell>);
  await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('Access denied'));
  expect(screen.getByRole('link', { name: 'Cashier Session' }).getAttribute('aria-current')).toBeNull();
});
