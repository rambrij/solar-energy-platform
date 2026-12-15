import SessionControls from './SessionControls';
import MarketplaceNavigation from './MarketplaceNavigation';
import { useEffect, useId, useRef, useState, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import {
  publicMarketplaceNavigation,
  availableNavigation,
  followWorkspaceLink,
  marketplacePublicPages,
  navigationItems,
  navigateWorkspace,
  navigationPath,
  normalizedPathname,
  selectedNavigation,
  requestNoticeDestination,
  type WorkspaceMode,
} from './navigation';
import { useLocationSearch, usePathname, useWorkspaceRoute } from './RouteOutlet';
import { usePermissions, hasNavigationPermission } from './usePermissions';

export function SolarMark() {
  return <svg viewBox="0 0 48 48" aria-hidden="true" focusable="false"><circle cx="31" cy="15" r="7" fill="currentColor" /><path d="M31 3v3m0 18v3M19 15h-3m30 0h-3M22 6l2 2m14 14 2 2M40 6l-2 2" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /><path d="M8 23h23l6 17H2z" fill="#173c64" stroke="#fff" strokeWidth="1.5" /><path d="M12 23 9 40m14-17 4 17M5 32h29" stroke="#91b5cf" strokeWidth="1.5" /><path d="M15 40v5m-5 0h15" stroke="#173c64" strokeWidth="2" /></svg>;
}

function CustomerShortcutIcon({ itemId }: { itemId: string }) {
  if (itemId === 'customer-cart') {
    return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
      <path d="M3 4h2l2.1 10.1a2 2 0 0 0 2 1.6h8.1a2 2 0 0 0 1.9-1.5L21 8H7" />
      <circle cx="10" cy="19" r="1.25" /><circle cx="18" cy="19" r="1.25" />
    </svg>;
  }
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <rect x="3.5" y="3.5" width="7" height="7" rx="1.5" />
    <rect x="13.5" y="3.5" width="7" height="7" rx="1.5" />
    <rect x="3.5" y="13.5" width="7" height="7" rx="1.5" />
    <rect x="13.5" y="13.5" width="7" height="7" rx="1.5" />
  </svg>;
}

export default function Shell({ mode, children, availableIds, marketplaceNavigation, customerDisplayName }: {
  mode: WorkspaceMode;
  children: ReactNode;
  availableIds?: string[];
  customerDisplayName?: string | null;
  marketplaceNavigation?: Pick<React.ComponentProps<typeof MarketplaceNavigation>, 'storefrontSlug' | 'categories' | 'categoriesUnavailable' | 'onBrowseCategories'>;
}) {
  const [open, setOpen] = useState(false);
  const route = useWorkspaceRoute(mode);
  const toggle = useRef<HTMLButtonElement>(null);
  const navigationRef = useRef<HTMLElement>(null);
  const mainContentRef = useRef<HTMLElement>(null);
  const previousRoute = useRef(route);
  const navigationId = useId();

  // /auth/me supplies the effective grants and active actor context. The
  // session snapshot is revalidated by usePermissions; all failures deny UI access.
  const { permissions, loading, error } = usePermissions();
  const pathname = usePathname();
  const noticeDestination=requestNoticeDestination(pathname,useLocationSearch());
  const customerAssociationSignInRequired = mode === 'online' && !loading && !permissions && !error &&
    normalizedPathname(pathname) === '/customer/associate';
  const customerRequestSignInRequired=mode==='online'&&!loading&&!permissions&&!error&&Boolean(noticeDestination);
  const vendorSignInRequired = mode === 'pos' && !loading && !permissions && !error;
  const allItems = navigationItems(mode);
  const featureFlaggedItems = availableNavigation(
    mode,
    new Set(availableIds ?? allItems.map(item => item.id))
  );
  const expectedActor = mode === 'pos' ? 'VENDOR' : 'CUSTOMER';
  const actorMatchesWorkspace = mode === 'pos'
    ? permissions?.actorType === expectedActor && permissions.tenantId !== null && Boolean(permissions.membershipId)
    : permissions?.actorType === expectedActor;
  const vendorContextRequired = mode === 'pos' && !loading && Boolean(permissions) && !actorMatchesWorkspace;
  const items = loading || !actorMatchesWorkspace
    ? []
    : featureFlaggedItems.filter(item =>
        hasNavigationPermission(item.id, permissions?.permissions ?? [])
      );

  // The platform-selected storefront remains public. Customer account routes and
  // every POS entry require their matching actor.
  const landing = mode === 'online' && route === 'solar-home';
  const publicRoute = mode === 'online' && (landing || ['storefront-products', 'storefront-packages'].includes(route) || marketplacePublicPages.some(guide => guide.route === route));
  const routeAllowed = publicRoute || (!loading && actorMatchesWorkspace && items.some(item => item.id === route));
  // Public storefront routes remain meaningful without a signed-in customer.
  const breadcrumbItems = publicRoute ? allItems : items;
  const selected = routeAllowed ? selectedNavigation(breadcrumbItems, route) : undefined;
  // Product discovery remains a public page, but it is reached from the
  // marketplace header rather than duplicated in the customer account menu.
  const pageHeading = selected ?? (mode === 'online' && route === publicMarketplaceNavigation.id
    ? publicMarketplaceNavigation
    : undefined);
  const groups = Array.from(new Set(items.map(item => item.group)));
  const customerHeaderActions = landing
    ? items.filter(item => ['customer-cart', 'customer-dashboard'].includes(item.id))
    : [];
  const defaultExpandedGroup = selected?.group && groups.includes(selected.group) ? selected.group : groups[0] ?? null;
  const [expandedGroup, setExpandedGroup] = useState<string | null>(() => defaultExpandedGroup);
  useEffect(() => { setExpandedGroup(defaultExpandedGroup); }, [route, defaultExpandedGroup, groups.join('|')]);
  const homePath = mode === 'pos' ? '/vendor/pos' : '/';

  function closeMobileMenu(restoreToggleFocus = false) {
    setOpen(false);
    if (restoreToggleFocus) toggle.current?.focus();
  }

  useEffect(() => {
    if (previousRoute.current !== route) {
      closeMobileMenu();
      const fromLanding = previousRoute.current === 'solar-home' && publicRoute && !window.location.hash;
      mainContentRef.current?.focus({ preventScroll: true });
      if (fromLanding && window.scrollY !== 0) {
        window.scrollTo({ top: 0, behavior: 'instant' });
      }
      previousRoute.current = route;
    }
  }, [route, publicRoute]);

  useEffect(() => {
    if (!open) return;

    // Put keyboard focus inside the drawer immediately. Keep Tab navigation
    // inside while it is open, and restore the menu button on Escape/close.
    const closeButton = navigationRef.current?.querySelector<HTMLButtonElement>('.workspace-drawer-close');
    (closeButton ?? navigationRef.current?.querySelector<HTMLElement>('a[href]'))?.focus();

    function onDocumentKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        closeMobileMenu(true);
        return;
      }
      if (event.key !== 'Tab' || !navigationRef.current) return;
      const focusable = Array.from(
        navigationRef.current.querySelectorAll<HTMLElement>('a[href], button:not([disabled])')
      ).filter(element => !element.closest('[hidden], [aria-hidden="true"]'));
      if (!focusable.length) return;
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (event.shiftKey && (document.activeElement === first || document.activeElement === toggle.current)) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first.focus();
      }
    }

    document.addEventListener('keydown', onDocumentKeyDown);
    return () => document.removeEventListener('keydown', onDocumentKeyDown);
  }, [open]);

  function navigate(event: ReactMouseEvent<HTMLAnchorElement>, id: string) {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    navigateWorkspace(mode, id);
    closeMobileMenu();
  }

  return (
    <div className={`app-shell app-shell-${mode}${landing ? ' app-shell-landing' : ''}`}>
      <a className="skip-link" href="#main-content">Skip to content</a>
      <header className="site-header">
        <a className="brand" href={homePath} onClick={mode === 'online' ? followWorkspaceLink : undefined} aria-label="Saumya Solar ENERGY FOR A BRIGHTER TOMORROW home">
          <span className="brand-mark"><SolarMark /></span>
          <span className="brand-copy">Saumya Solar{' '}<small>ENERGY FOR A BRIGHTER TOMORROW</small></span>
        </a>
        {mode === 'online' && <MarketplaceNavigation route={route} {...marketplaceNavigation} />}
        <div className="header-tools">
          {customerHeaderActions.length > 0 && <nav className="customer-header-actions" aria-label="Customer shortcuts">
            {customerHeaderActions.map(item =>
              <a key={item.id} className={`customer-header-action customer-header-action-${item.id === 'customer-cart' ? 'cart' : 'dashboard'}`}
                href={item.path} onClick={followWorkspaceLink} aria-label={item.label} title={item.label}>
                <CustomerShortcutIcon itemId={item.id} />
                <span>{item.label}</span>
              </a>
            )}
          </nav>}
          <SessionControls greetCustomer={mode === 'online'} loginAudience={mode === 'pos' ? 'vendor' : 'customer'} customerDisplayName={customerDisplayName} />
        </div>
      </header>

      {mode === 'pos' && <div className="workspace-bar">
        <span className="workspace-label"><span className="status-dot" />Retail Workspace</span>
        <span className="workspace-context">Store Operations</span>
        <span className="workspace-bar-note" aria-label="Authenticated vendor and assigned branch">
          <strong>{permissions?.vendorName || 'Vendor workspace'}</strong>
          <span>{permissions?.branchName || (permissions?.branchId != null ? 'Branch #' + permissions.branchId : 'Branch unavailable')}</span>
        </span>
      </div>}

      <div className="workspace-layout">
        {!landing && <aside className={`workspace-menu ${open ? 'menu-open' : ''}`} role={open ? 'dialog' : undefined} aria-modal={open ? true : undefined} aria-label="Workspace menu">
          {open && <div className="workspace-menu-backdrop" aria-hidden="true" onClick={() => closeMobileMenu(true)} />}
          <button type="button" ref={toggle} className="workspace-menu-toggle" aria-label={open ? 'Close workspace menu' : 'Open workspace menu'} aria-expanded={open} aria-controls={navigationId} onClick={() => setOpen(value => !value)}>
            <span aria-hidden="true">{open ? '×' : '☰'}</span> {open ? 'Close workspace menu' : 'Open workspace menu'}
          </button>
          <nav ref={navigationRef} id={navigationId} className="workspace-navigation" aria-label="Workspace sections">
            <div className="workspace-drawer-header">
              <span>{mode === 'pos' ? 'Store operations' : 'Customer'} navigation</span>
              <button type="button" className="workspace-drawer-close" aria-label="Close workspace navigation" onClick={() => closeMobileMenu(true)}>×</button>
            </div>
            <div className="workspace-menu-heading">
              <span className="workspace-menu-kicker">WORKSPACE</span>
              <strong>{mode === 'pos' ? 'Store operations' : 'Customer account'}</strong>
              <span>{mode === 'pos' ? 'Sales, stock and service' : 'Browse and manage purchases'}</span>
            </div>
            {groups.map((group, index) => {
              const expanded = expandedGroup === group;
              const groupId = `workspace-group-${index}`;
              return <div className={`workspace-menu-group ${selected?.group === group ? 'is-active' : ''} ${expanded ? 'is-expanded' : ''}`} key={group}>
                <h2><button type="button" className="workspace-menu-group-toggle" aria-expanded={expanded} aria-controls={groupId}
                  onClick={() => setExpandedGroup(current => current === group ? null : group)}>
                  <span>{group}</span>
                  <span className="workspace-current-section">{selected?.group === group ? 'Current section' : ''}</span>
                  <span className="workspace-group-chevron" aria-hidden="true">{expanded ? '−' : '+'}</span>
                </button></h2>
                <ul id={groupId} hidden={!expanded}>{items.filter(item => item.group === group).map(item => <li key={item.id}>
                  <a href={navigationPath(mode, item.id)} aria-current={selected?.id === item.id ? 'page' : undefined} onClick={event => navigate(event, item.id)}>
                    <span>{item.label}</span>
                    {selected?.id === item.id && <><span className="navigation-active-mark" aria-hidden="true" /><span className="navigation-current-text" aria-hidden="true">Current page</span></>}
                  </a>
                </li>)}</ul>
              </div>;
            })}
            <div className="workspace-menu-foot"><span className="status-dot" /> Your workspace is connected</div>
          </nav>
        </aside>}

        <div className="workspace-content">
          {!landing && <div className="workspace-topline">
            <nav className="workspace-breadcrumb" aria-label="Breadcrumb">
              <ol>
                <li><a href={homePath} onClick={mode === 'online' ? followWorkspaceLink : undefined}>{mode === 'pos' ? 'Store POS' : 'Home'}</a></li>
                {selected && <>
                  {(mode !== 'online' || selected.group !== selected.label) && <li><a href={navigationPath(mode, breadcrumbItems.find(item => item.group === selected.group)?.id ?? selected.id)}>{selected.group}</a></li>}
                  <li aria-current="page"><span>{selected.label}</span></li>
                </>}
              </ol>
            </nav>
            {!publicRoute && <span className="workspace-mode-label">{mode === 'pos' ? 'RETAIL OPERATIONS' : 'CUSTOMER PORTAL'}</span>}
          </div>}
          {pageHeading && <div className="workspace-page-heading">
            <div><h1>{pageHeading.label}</h1><p>{pageHeading.description}</p></div>
            {selected && (mode !== 'online' || publicRoute) && <span className="workspace-page-group">{selected.group}</span>}
          </div>}
          <main ref={mainContentRef} tabIndex={-1} id="main-content" className={`workspace ${mode === 'pos' ? 'pos-workspace' : 'marketplace-workspace'} workspace-page-${route}`}>
            {loading && !publicRoute
              ? <p role="status">Checking your workspace access…</p>
              : customerAssociationSignInRequired
                ? <section aria-labelledby="association-sign-in-title">
                    <h1 id="association-sign-in-title">Sign in to link your in-store purchase</h1>
                    <p>Use your own customer account to review and approve the link.</p>
                    {children}
                  </section>
              : customerRequestSignInRequired
                ? <section className="workspace-error">
                    <h1>Sign in to open your request</h1>
                    <p>Use the customer account linked to this request. After signing in, this page will open the requested record.</p>
                  </section>
              : vendorSignInRequired
                ? <section className="workspace-error vendor-auth-prompt" aria-labelledby="vendor-sign-in-title">
                    <h1 id="vendor-sign-in-title">{noticeDestination?'Sign in to view the enquiry':'Sign in to Store POS'}</h1>
                    {noticeDestination?<p>Use your named vendor staff account. The enquiry is available only to staff with access to it.</p>:<>
                      <p>Store POS is available to authorized Vendor Admins and Vendor Employees.</p>
                      <p>Sign in using your named vendor staff account to open a cashier session, serve walk-in customers and perform the POS operations assigned to your role. New employee accounts must be created by your Vendor Admin.</p>
                    </>}
                    {children}
                  </section>
                : vendorContextRequired
                ? <section className="workspace-error vendor-auth-prompt" aria-labelledby="vendor-context-title">
                    <h1 id="vendor-context-title">Vendor workspace sign-in required</h1>
                    <p>{permissions?.actorType === 'CUSTOMER'
                      ? 'You are signed in with a Global Customer identity. Store POS is available only in an authenticated Vendor context.'
                      : permissions?.actorType === 'PLATFORM'
                        ? 'You are signed in with a Platform identity. Store POS is available only in an authenticated Vendor context.'
                        : 'Your Vendor identity does not include an active tenant membership. Store POS is available only to an active Vendor member.'}</p>
                    <p>Use a named Vendor Admin or Vendor Employee account. When your identity also has an active Vendor membership, use “Switch to Vendor workspace” in the header. Platform identities must use separate credentials.</p>
                  </section>
                : routeAllowed
                  ? children
                  : <section className="access-denied" role="alert">
                      <h2>Access denied</h2>
                      <p>Your account does not have the effective permission required for this page.</p>
                      <p>Choose an authorized page from the workspace menu or contact your administrator.</p>
                    </section>}
          </main>
        </div>
      </div>
      <footer className="site-footer"><span>Saumya Solar Energy</span><span>Smarter energy. Thoughtful service.</span></footer>
    </div>
  );
}
