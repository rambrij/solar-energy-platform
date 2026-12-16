import type { MouseEvent } from 'react';
export const marketplaceGuides = [
  { route: 'solar-technology', path: '/solar-technology', label: 'Solar Technology' },
  { route: 'mounting-structures', path: '/mounting-structures', label: 'Mounting Guide' },
] as const;

export function requestReference(search: string, parameter = 'request') {
  const value = new URLSearchParams(search).get(parameter);
  return value && /^[1-9][0-9]*$/.test(value) && Number.isSafeInteger(Number(value)) ? value : undefined;
}

export const requestSignupReturnKey='customer-request-signup-return';

export function requestNoticeDestination(path: string, search: string) {
  if (path === '/customer/dashboard' || path === '/vendor/enquiries') {
    const id = requestReference(search);
    return id ? path+'?request='+id : undefined;
  }
  if (path === '/customer/quotations') {
    const id = requestReference(search,'quotation');
    return id ? path+'?quotation='+id : undefined;
  }
  return undefined;
}

export const marketplaceQuotePage = { route: 'request-quote', path: '/request-quote', label: 'Request a Quote / Survey' } as const;
export const marketplaceAboutPage = { route: 'about', path: '/about', label: 'About' } as const;
export const marketplaceInfoPages = [
  marketplaceAboutPage,
  marketplaceQuotePage,
] as const;
export const marketplacePublicPages = [...marketplaceGuides, ...marketplaceInfoPages];

export type WorkspaceMode = 'pos' | 'online';
export type NavigationItem = {
  id: string;
  label: string;
  group: string;
  description: string;
  path: string;
};

const pos: NavigationItem[] = [
  { id: 'checkout', label: 'Cashier Session', group: 'POS', description: 'Open your register and create walk-in sales using the existing outlet catalogue.', path: '/vendor/pos' },
  { id: 'current-sale', label: 'Current Bill', group: 'POS', description: 'Review the active sale, buyer details, discounts and cash tender.', path: '/vendor/pos/current-sale' },
  { id: 'reserved-pos-checkout', label: 'Held Bills', group: 'POS', description: 'Continue or review existing unpaid walk-in reservations.', path: '/vendor/pos/held-bills' },
  { id: 'order-history', label: 'Sales History', group: 'POS', description: 'Find completed sales and open their existing receipt or return actions.', path: '/vendor/pos/sales-history' },
  { id: 'sale-receipt', label: 'Current Receipt', group: 'POS', description: 'Review, reprint or download the currently selected receipt.', path: '/vendor/pos/receipt' },
  { id: 'pos-returns', label: 'After-sale Service', group: 'After-Sale', description: 'Review returns and inspection details for completed sales.', path: '/vendor/pos/after-sales' },
  { id: 'cash-refunds', label: 'Cash Refunds', group: 'After-Sale', description: 'Review and record cash refunds using the existing refund workflow.', path: '/vendor/pos/refunds' },
  { id: 'category-management', label: 'Categories', group: 'Catalogue & Inventory', description: 'Manage the categories already available to this outlet.', path: '/vendor/pos/categories' },
  { id: 'product-management', label: 'Manage Products', group: 'Catalogue & Inventory', description: 'Maintain the products available in the outlet catalogue.', path: '/vendor/pos/products' },
  { id: 'solar-package-management', label: 'Solar Packages & Images', group: 'Catalogue & Inventory', description: 'Build tenant-owned solar system packages and manage product image assets.', path: '/vendor/pos/solar-packages' },
  { id: 'stock-receiving', label: 'Receive Stock', group: 'Catalogue & Inventory', description: 'Record stock receipts using the existing inventory workflow.', path: '/vendor/pos/stock' },
  { id: 'warehouse-transfers', label: 'Warehouses & Transfers', group: 'Catalogue & Inventory', description: 'Manage tenant warehouses and auditable branch/warehouse stock transfers.', path: '/vendor/pos/warehouses' },
  { id: 'supplier-management', label: 'Suppliers', group: 'Procurement', description: 'Manage tenant-owned suppliers and product SKU mappings.', path: '/vendor/pos/suppliers' },
  { id: 'purchase-order-management', label: 'Purchase Orders', group: 'Procurement', description: 'Create, submit, approve, order and receive supplier purchase orders.', path: '/vendor/pos/purchase-orders' },
  { id: 'register', label: 'Opening Float & Drawer', group: 'Store Management', description: 'Review the current drawer, cash movements and shift closing controls.', path: '/vendor/pos/register' },
  { id: 'shift-history', label: 'Drawer Records', group: 'Store Management', description: 'Review your recorded closed-shift drawer snapshots.', path: '/vendor/pos/drawer-records' },
  { id: 'shift-reviews', label: 'Supervisor Shift Review', group: 'Store Management', description: 'Review existing shifts awaiting supervisor action.', path: '/vendor/pos/shift-review' },
  { id: 'terminal-tender-review', label: 'Terminal Verification', group: 'Store Management', description: 'Resolve existing terminal tender verification items.', path: '/vendor/pos/terminal-verification' },
  { id: 'store-settings', label: 'Outlet & Payment Settings', group: 'Store Management', description: 'Review the current outlet and payment configuration.', path: '/vendor/pos/settings' },
  { id: 'promotion-history', label: 'Discount Audit', group: 'Reports', description: 'Review the existing promotion and discount audit trail.', path: '/vendor/pos/discount-audit' },
  { id: 'sales-insights', label: 'Sales Insights', group: 'Reports', description: 'Review available sales reporting for this workspace.', path: '/vendor/pos/sales-insights' },
  { id: 'refund-insights', label: 'Refund Insights', group: 'Reports', description: 'Review available refund reporting for this workspace.', path: '/vendor/pos/refund-insights' },
  { id: 'cashier-sales-insights', label: 'Cashier Sales', group: 'Reports', description: 'Review existing cashier sales reporting.', path: '/vendor/pos/cashier-sales' },
  { id: 'vendor-reports', label: 'Vendor Performance', group: 'Reports', description: 'Tenant-wide sales, outlet, product, tender and refund reporting.', path: '/vendor/reports' },
  { id: 'vendor-invoices', label: 'Invoice Register', group: 'Finance', description: 'Review invoices and confirmed payment totals for this vendor tenant.', path: '/vendor/invoices' },
  { id: 'role-management', label: 'Roles & Permissions', group: 'Administration', description: 'Manage tenant roles and their permission grants.', path: '/vendor/pos/roles' },
  { id: 'employee-management', label: 'Employees', group: 'Administration', description: 'Invite employees and manage roles, branch and register assignments.', path: '/vendor/pos/employees' },
  { id: 'vendor-profile', label: 'Vendor Profile', group: 'Administration', description: 'Manage your tenant-owned business profile and storefront contact details.', path: '/vendor/profile' },
  { id: 'vendor-customer-crm', label: 'Customers & CRM', group: 'Customer Management', description: 'Review verified customer relationships and vendor-private CRM notes.', path: '/vendor/customers' },
  { id: 'vendor-enquiries', label: 'Enquiries', group: 'Customer Management', description: 'Review and manage product enquiries, quotation requests and site survey requests.', path: '/vendor/enquiries' },
  { id: 'vendor-site-surveys', label: 'Site Surveys', group: 'Customer Management', description: 'Schedule and record site surveys linked to existing vendor leads.', path: '/vendor/pos/site-surveys' },
  { id: 'vendor-quotations', label: 'Quotations', group: 'Customer Management', description: 'Create price-snapshotted quotations and manage revisions for assigned leads.', path: '/vendor/pos/quotations' },
  { id: 'shipment-management', label: 'Shipments', group: 'Fulfilment', description: 'Register tracking for paid online orders and append shipment events.', path: '/vendor/shipments' },
  { id: 'installation-management', label: 'Installations', group: 'Fulfilment', description: 'Assign engineers and track solar installation jobs for paid customer orders.', path: '/vendor/installations' },
  { id: 'service-requests', label: 'Service Requests', group: 'Customer Management', description: 'Manage tenant-owned customer support cases, assignments and service history.', path: '/vendor/service-requests' },
  { id: 'warranty-management', label: 'Warranty Coverage', group: 'Fulfilment', description: 'Register and review immutable warranty coverage for paid customer order items.', path: '/vendor/warranties' },
  { id: 'vendor-warranty-claims', label: 'Warranty Claims', group: 'Customer Management', description: 'Triage claims, assign service staff, inspect and resolve approved repair or replacement work.', path: '/vendor/warranty-claims' },
  { id: 'vendor-service-visits', label: 'Engineer Visits', group: 'Customer Management', description: 'Schedule and manage engineer visits for warranty claims and general service requests.', path: '/vendor/service-visits' },
  { id: 'vendor-online-returns', label: 'Online Returns', group: 'After-Sale', description: 'Review delivered online order return requests and configure the tenant return window.', path: '/vendor/online-returns' },
];

// Public product discovery is an application route linked from the marketplace
// header, not a customer account sidebar destination. Keep its route metadata
// canonical for route authorization and control-inventory checks.
export const publicMarketplaceNavigation: NavigationItem = {
  id: 'storefront-products', label: 'Solar Products', group: 'Catalogue',
  description: 'Explore panels, inverters, batteries and mounting equipment.', path: '/shop'
};

const online: NavigationItem[] = [
  { id: 'customer-cart', label: 'Cart', group: 'Cart', description: 'Review your items, quantities and order estimate.', path: '/customer/cart' },
  { id: 'online-checkout', label: 'Checkout', group: 'Cart', description: 'Choose a delivery address, pay, and confirm your order.', path: '/customer/reserved-cart' },
  { id: 'saved-vendor-carts', label: 'Saved Vendor Carts', group: 'Cart', description: 'Load and restore your archived vendor carts.', path: '/customer/saved-carts' },
  { id: 'customer-dashboard', label: 'My Dashboard', group: 'Account', description: 'See a private overview of your global account, vendor orders and current cart.', path: '/customer/dashboard' },
  { id: 'customer-purchases', label: 'Your Purchases', group: 'Purchases', description: 'Track your online and verified in-store purchases across vendors. Unpaid drafts are not confirmed purchases.', path: '/customer/purchases' },
  { id: 'customer-quotations', label: 'My Quotations', group: 'Purchases', description: 'Compare vendor quotation revisions with the prices and taxes recorded when each was sent. Accept or reject a valid offer.', path: '/customer/quotations' },
  { id: 'customer-installations', label: 'My Installations', group: 'Purchases', description: 'See your solar installation schedule and vendor-shared progress history.', path: '/customer/installations' },
  { id: 'customer-service-requests', label: 'Service & Support', group: 'Purchases', description: 'Request help with your paid orders and follow vendor updates.', path: '/customer/service-requests' },
  { id: 'customer-online-returns', label: 'Online Returns', group: 'Purchases', description: 'Request returns for eligible delivered online orders and follow vendor decisions.', path: '/customer/returns' },
  { id: 'customer-warranties', label: 'My Warranties', group: 'Purchases', description: 'Review warranty coverage registered for your paid purchases.', path: '/customer/warranties' },
  { id: 'customer-warranty-claims', label: 'Warranty Claims', group: 'Purchases', description: 'Submit claims against active coverage and follow vendor decisions and resolution.', path: '/customer/warranty-claims' },
  { id: 'customer-service-visits', label: 'Engineer Visits', group: 'Purchases', description: 'Follow engineer visit schedules and customer-shared reports for your cases.', path: '/customer/service-visits' },
  { id: 'customer-profile', label: 'My Profile', group: 'Account', description: 'Manage your global customer display name and account details.', path: '/customer/profile' },
];

export const navigationItems = (mode: WorkspaceMode): NavigationItem[] => mode === 'pos' ? pos : online;

export function availableNavigation(mode: WorkspaceMode, ids: ReadonlySet<string>) {
  return navigationItems(mode).filter(item => ids.has(item.id));
}

export function selectedNavigation(items: NavigationItem[], routeId: string): NavigationItem | undefined {
  return items.find(item => item.id === routeId);
}

export function navigationPath(mode: WorkspaceMode, id: string, currentPath = window.location.pathname) {
  // Public catalogue navigation lives in the marketplace header, not in the
  // customer workspace sidebar. Keep its canonical path helper for header and
  // related-page links without modelling it as a customer account destination.
  if (mode === 'online' && id === 'storefront-products') {
    const storefront = vendorStorefrontLocation(currentPath);
    return storefront?.section === 'products' ? `/vendors/${encodeURIComponent(storefront.slug)}/products` : '/shop';
  }
  const item = navigationItems(mode).find(candidate => candidate.id === id);
  if (!item) return mode === 'pos' ? '/vendor/pos' : '/shop';
  return item.path;
}

export function normalizedPathname(pathname: string) {
  const pathOnly = pathname.split(/[?#]/, 1)[0] || '/';
  if (pathOnly === '/') return '/';
  let normalized = pathOnly;
  while (normalized.length > 1 && normalized.endsWith('/')) normalized = normalized.slice(0, -1);
  return normalized;
}

export function solarPackagesPath(slug: string) {
  return `/vendors/${encodeURIComponent(slug)}/solar-packages`;
}

export function solarPackageDetailId(pathname: string): number | undefined {
  const storefront = vendorStorefrontLocation(pathname);
  return storefront?.section === 'solar-packages' && storefront.id ? Number(storefront.id) : undefined;
}

function pathMatchesRoute(pathname: string, routePath: string) {
  const path = normalizedPathname(pathname);
  const route = normalizedPathname(routePath);
  return path === route || path.startsWith(route + '/');
}

export function resolveWorkspaceRoute(mode: WorkspaceMode, pathname = window.location.pathname) {
  const items = navigationItems(mode);
  const path = normalizedPathname(pathname);

  if (mode === 'online') {
    const guide = marketplacePublicPages.find(item => item.path === path);
    if (guide) return guide.route;
    if (path === '/customer/associate') return 'customer-purchases';
    // Do not let the generic /shop navigation entry claim malformed or unknown shop URLs.
    if (path.startsWith('/shop/')) return 'not-found';
    if (path === '/') return 'solar-home';
    if (path === '/shop') return 'storefront-products';
    const storefront = vendorStorefrontLocation(path);
    if (storefront) return storefront.section === 'solar-packages' ? 'storefront-packages' : 'storefront-products';
    if (path === '/customer') return 'customer-dashboard';
  }

  const match = items
    .filter(item => {
      const routePath = normalizedPathname(item.path);
      return routePath === path || (routePath !== '/vendor/pos' && pathMatchesRoute(path, routePath));
    })
    .sort((a, b) => normalizedPathname(b.path).length - normalizedPathname(a.path).length)[0];
  return match?.id ?? 'not-found';
}

const vendorStorefrontPath = /^\/vendors\/([^/]+)\/(products|solar-packages)(?:\/([1-9][0-9]*))?$/;

export function vendorStorefrontLocation(pathname: string) {
  const match = vendorStorefrontPath.exec(normalizedPathname(pathname));
  if (!match) return undefined;
  try {
    const slug = decodeURIComponent(match[1]);
    const section = match[2] === 'products' ? 'products' : 'solar-packages';
    const id = match[3];
    if (slug.includes('/') || (section === 'solar-packages' && id && !Number.isSafeInteger(Number(id)))) return undefined;
    return { slug, section, id };
  } catch {
    return undefined;
  }
}

export function followWorkspaceLink(event: MouseEvent<HTMLAnchorElement>) {
  if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return false;
  event.preventDefault();
  const { pathname, search, hash } = event.currentTarget;
  navigateTo(pathname + search + hash);
  return true;
}

export function navigateTo(destination: string, historyMode: 'push' | 'replace' = 'push') {
  if (window.location.pathname + window.location.search + window.location.hash === destination) return;
  if (historyMode === 'replace') window.history.replaceState({}, '', destination);
  else window.history.pushState({}, '', destination);
  window.dispatchEvent(new PopStateEvent('popstate'));
}

export function navigateWorkspace(mode: WorkspaceMode, id: string, currentPath = window.location.pathname) {
  navigateTo(navigationPath(mode, id, currentPath));
}

export function customerReservationPath(reference: string) {
  return navigationPath('online', 'online-checkout') + '?' + new URLSearchParams({ reservation: reference });
}
