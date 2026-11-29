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

const online: NavigationItem[] = [
  { id: 'vendor-directory', label: 'Find Energy Partners', group: 'Shop', description: 'Discover independent solar vendors and open a vendor storefront.', path: '/vendors' },
  { id: 'storefront-products', label: 'Vendor Catalogue', group: 'Shop', description: 'Browse products from the selected vendor and review product details.', path: '/vendors/:vendorSlug/products' },
  { id: 'customer-cart', label: 'My Single-Vendor Cart', group: 'Cart', description: 'Review your active vendor cart, quantities and server-calculated estimate.', path: '/customer/cart' },
  { id: 'online-checkout', label: 'Reserve Vendor Cart', group: 'Cart', description: 'Review existing reservation and checkout steps for your vendor cart.', path: '/customer/reserved-cart' },
  { id: 'saved-vendor-carts', label: 'Saved Vendor Carts', group: 'Cart', description: 'Load and restore your archived vendor carts.', path: '/customer/saved-carts' },
  { id: 'customer-dashboard', label: 'My Dashboard', group: 'Account', description: 'See a private overview of your global account, vendor orders and current cart.', path: '/customer/dashboard' },
  { id: 'customer-purchases', label: 'Your Purchases', group: 'Purchases', description: 'Review your existing marketplace purchase history.', path: '/customer/purchases' },
  { id: 'customer-quotations', label: 'My Quotations', group: 'Purchases', description: 'Review vendor quotations, compare revisions and accept or reject a valid offer.', path: '/customer/quotations' },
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
  const id = routeId.replace(/^#/, '');
  return items.find(item => item.id === id);
}

export function navigationPath(mode: WorkspaceMode, id: string, currentPath = window.location.pathname) {
  const item = navigationItems(mode).find(candidate => candidate.id === id);
  if (!item) return mode === 'pos' ? '/vendor/pos' : '/vendors';
  if (mode === 'online' && id === 'storefront-products') {
    const storefront = vendorStorefrontLocation(currentPath);
    return storefront ? `/vendors/${encodeURIComponent(storefront.slug)}/products` : '/vendors';
  }
  return item.path;
}

export function normalizedPathname(pathname: string) {
  const pathOnly = pathname.split(/[?#]/, 1)[0] || '/';
  if (pathOnly === '/') return '/';
  let normalized = pathOnly;
  while (normalized.length > 1 && normalized.endsWith('/')) normalized = normalized.slice(0, -1);
  return normalized;
}

function pathMatchesRoute(pathname: string, routePath: string) {
  const path = normalizedPathname(pathname);
  const route = normalizedPathname(routePath);
  return path === route || path.startsWith(route + '/');
}

export function resolveWorkspaceRoute(mode: WorkspaceMode, pathname = window.location.pathname, hash = window.location.hash) {
  const items = navigationItems(mode);
  let path = normalizedPathname(pathname);
  const legacyId = hash.replace(/^#/, '');
  if (mode === 'pos' && path === '/vendor/pos' && items.some(item => item.id === legacyId)) return legacyId;
  if (mode === 'pos' && path === '/vendor') return 'checkout';

  if (mode === 'online') {
    // The purchase-association consent flow belongs to the signed-in customer
    // purchase area; it is not public vendor discovery.
    if (path === '/customer/associate') return 'customer-purchases';
    // Storefront slugs are public route selectors, not authorization evidence.
    if (path === '/vendors' || path === '/marketplace/vendors' || path === '/marketplace/catalogue') return 'vendor-directory';
    if (vendorStorefrontLocation(path)) return 'storefront-products';
    if (path === '/customer') return 'customer-dashboard';
    if (path.startsWith('/marketplace/')) path = '/customer/' + path.slice('/marketplace/'.length);
  }

  // Prefer the most specific registered route so details below a page retain
  // the same parent navigation item. Segment boundaries prevent false prefixes.
  const match = items
    .filter(item => {
      // The workspace root is a landing page, not a wildcard for every child URL.
      const routePath = normalizedPathname(item.path);
      return routePath === path || (!['/vendor/pos', '/vendors'].includes(routePath) && pathMatchesRoute(path, routePath));
    })
    .sort((a, b) => normalizedPathname(b.path).length - normalizedPathname(a.path).length)[0];
  if (match) return match.id;

  if (mode === 'online' && (path === '/' || path === '/marketplace')) return 'vendor-directory';
  return 'not-found';
}

const vendorStorefrontPath = /^\/vendors\/([^/]+)(?:\/products(?:\/([^/]+))?)?$/;

export function vendorStorefrontLocation(pathname: string) {
  const match = vendorStorefrontPath.exec(normalizedPathname(pathname));
  if (!match) return undefined;
  try {
    const slug = decodeURIComponent(match[1]);
    return slug.includes('/') ? undefined : { slug, product: match[2] };
  } catch {
    return undefined;
  }
}

export function navigateTo(destination: string) {
  if (window.location.pathname + window.location.search + window.location.hash === destination) return;
  window.history.pushState({}, '', destination);
  window.dispatchEvent(new PopStateEvent('popstate'));
}

export function navigateWorkspace(mode: WorkspaceMode, id: string, currentPath = window.location.pathname) {
  navigateTo(navigationPath(mode, id, currentPath));
}

export function customerReservationPath(reference: string) {
  return navigationPath('online', 'online-checkout') + '?' + new URLSearchParams({ reservation: reference });
}
