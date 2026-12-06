import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import AppRouter from './AppRouter';
import { marketplaceApi } from './marketplaceApi';
import { navigateTo, requestSignupReturnKey } from './navigation';
import { signIn, useSession, verifyCustomerEmail, type ActorType } from './session';

vi.mock('./session', () => ({ useSession: vi.fn(), restoreSession: vi.fn(), signIn:vi.fn(), verifyCustomerEmail:vi.fn() }));
vi.mock('./marketplaceApi', () => ({ marketplaceApi: vi.fn() }));
vi.mock('./App', () => ({ default: () => <p>Vendor POS surface</p> }));
vi.mock('./PlatformApp', () => ({ default: () => <p>Platform administration surface</p> }));
vi.mock('./PlatformHealthWidget', () => ({ default: () => null }));

function authenticate(actorType?: ActorType) {
  const vendor = actorType === 'VENDOR';
  vi.mocked(useSession).mockReturnValue({
    status: actorType ? 'authenticated' : 'anonymous', loading: false, refreshing: false, error: null,
    account: actorType ? {
      username: 'actor@example.test', actorType, availableActorTypes: [actorType],
      tenantId: vendor ? 7 : null, branchId: vendor ? 2 : null, membershipId: vendor ? '7:actor@example.test' : null,
      permissions: actorType === 'PLATFORM' ? ['PLATFORM_ANALYTICS_VIEW'] : vendor ? ['POS_VIEW'] : ['CUSTOMER'],
    } : null,
  });
}

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  sessionStorage.clear();
  window.history.replaceState({}, '', '/');
});

it('opens the platform-selected public storefront and product URLs without granting commercial workspace access', async () => {
  authenticate();
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/marketplace/storefront') return { id: 7, slug: 'solar', name: 'Solar Vendor', active: true };
    if (path.endsWith('/products/12')) return { id: 12, vendorName: 'Solar Vendor', name: 'Public panel', sku: 'P12', unitPrice: 12, unitTotal: 12, unitTax: 0, inStock: true };
    return { vendorSlug: 'solar', vendorName: 'Solar Vendor', items: [], categories: [], totalElements: 0 };
  });
  render(<AppRouter />);
  expect(await screen.findByRole('heading', { name: 'Make more of every sunrise.' })).toBeTruthy();
  expect(screen.queryByText('Solar Vendor')).toBeNull();
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.includes('/catalogue'))).toBe(false);
  fireEvent.click(screen.getByRole('link', { name: 'Explore products' }));
  await waitFor(()=>expect(window.location.pathname).toBe('/vendors/solar/products'));
  expect(screen.getByRole('heading', { name: 'Solar Products' })).toBeTruthy();
  expect(screen.queryByRole('heading', { name: 'Solar Vendor' })).toBeNull();
  expect(screen.queryByText('Sign in with a customer account to add products to your cart.')).toBeNull();
  act(() => navigateTo('/vendors/solar/products/12'));
  expect(await screen.findByRole('heading', { name: 'Public panel' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: /add to cart/i })).toBeNull();
  expect(screen.queryByText('Vendor POS surface')).toBeNull();
  act(() => navigateTo('/customer/cart'));
  expect(screen.getByRole('alert').textContent).toContain('Access denied');
  expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/cart');
});


it.each([
  { actor: undefined, url: '/vendors/solar/solar-packages/961007?source=bookmark#details' },
  { actor: 'CUSTOMER', url: '/vendors/solar/solar-packages/961007?source=bookmark#details' },
  { actor: 'VENDOR', url: '/vendors/solar/solar-packages/961007?source=bookmark#details' },
  { actor: 'PLATFORM', url: '/vendors/solar/solar-packages/961007?source=bookmark#details' },
] as const)('opens the selected package detail for $actor without changing purchase permissions', async ({ actor, url }) => {
  authenticate(actor);
  const detailEndpoint = '/api/v1/marketplace/vendors/solar/packages/961007';
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/marketplace/storefront') {
      return { id: 7, slug: 'solar', name: 'Solar Vendor', active: true };
    }
    if (path === detailEndpoint) {
      return {
        id: 961007, sku: 'SOL-3KW', name: 'Solar Home 3 kW Package', brand: 'Test Solar',
        systemType: 'ON_GRID', batteryIncluded: false, systemCapacityKw: 3,
        packagePrice: 125000, taxRate: 5, inStock: true, version: 1, items: [],
      };
    }
    throw new Error('Unexpected marketplace endpoint: ' + path);
  });
  window.history.replaceState({}, '', url);
  render(<AppRouter />);

  expect(await screen.findByRole('heading', { level: 1, name: 'Solar Home 3 kW Package' })).toBeTruthy();
  expect(window.location.pathname + window.location.search + window.location.hash)
    .toBe('/vendors/solar/solar-packages/961007?source=bookmark#details');
  expect(Boolean(screen.queryByRole('button', { name: 'Add to Cart' }))).toBe(actor === 'CUSTOMER');
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path === detailEndpoint)).toBe(true);
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.includes('/catalogue'))).toBe(false);
  for (const removedPath of ['/shop/solar-packages', '/shop/solar-packages/961007']) {
    vi.mocked(marketplaceApi).mockClear();
    act(() => navigateTo(removedPath));
    expect(screen.getByRole('heading', { name: 'Page not found' })).toBeTruthy();
    expect(window.location.pathname).toBe(removedPath);
    expect(marketplaceApi).not.toHaveBeenCalled();
  }
});

it.each(['/vendors/other/solar-packages', '/vendors/other/solar-packages/961007'])(
  'rejects a package URL for an unselected vendor at %s without fetching packages',
  async path => {
    authenticate('CUSTOMER');
    vi.mocked(marketplaceApi).mockImplementation(async endpoint =>
      endpoint === '/api/v1/marketplace/storefront' ? { slug: 'solar', name: 'Solar Vendor' } : {});
    window.history.replaceState({}, '', path);
    render(<AppRouter />);

    expect(await screen.findByRole('heading', { name: 'Storefront not found' })).toBeTruthy();
    expect(window.location.pathname).toBe(path);
    expect(vi.mocked(marketplaceApi).mock.calls.some(([endpoint]) => endpoint.includes('/packages'))).toBe(false);
  },
);

it('does not expose a legacy public vendor-directory route', () => {
  authenticate('CUSTOMER');
  window.history.replaceState({}, '', '/vendors');
  render(<AppRouter />);
  expect(screen.getByRole('heading', { name: 'Page not found' })).toBeTruthy();
  expect(screen.queryByRole('link', { name: /Explore .*vendors?/i })).toBeNull();
  expect(marketplaceApi).not.toHaveBeenCalled();
});

it.each(['/shop/solar-packages/0', '/shop/solar-packages/abc', '/shop/unknown'])(
  'does not route malformed shop URL %s into the marketplace',
  path => {
    authenticate();
    window.history.replaceState({}, '', path);
    render(<AppRouter />);
    expect(screen.getByRole('heading', { name: 'Page not found' })).toBeTruthy();
    expect(marketplaceApi).not.toHaveBeenCalled();
  },
);

it.each(['CUSTOMER', 'VENDOR', 'PLATFORM'] as const)('rechecks %s access when navigating across workspace URLs', actor => {
  authenticate(actor);
  vi.mocked(marketplaceApi).mockResolvedValue({ items: [] });
  window.history.replaceState({}, '', '/customer/cart');
  render(<AppRouter />);
  expect(Boolean(screen.queryByRole('heading', { name: 'Cart', level: 1 }))).toBe(actor === 'CUSTOMER');
  act(() => navigateTo('/vendor/pos'));
  expect(Boolean(screen.queryByText('Vendor POS surface'))).toBe(actor === 'VENDOR');
  act(() => navigateTo('/platform'));
  expect(Boolean(screen.queryByText('Platform administration surface'))).toBe(actor === 'PLATFORM');
  expect(screen.queryByText('Vendor POS surface')).toBeNull();
});

it.each([
  ['/solar-technology', 'Solar Technology', 'Compare panel technologies', '/mounting-structures', 'Mounting Guide'],
  ['/mounting-structures', 'Mounting Guide', 'Compare mounting options', '/solar-technology', 'Solar Technology'],
])('opens the public guide at %s and links to the related guide without a selected seller', async (path, title, section, relatedPath, relatedTitle) => {
  authenticate();
  vi.mocked(marketplaceApi).mockRejectedValue(new Error('No online seller'));
  window.history.replaceState({}, '', path);
  render(<AppRouter />);

  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy();
  expect(screen.getByRole('heading', { name: section })).toBeTruthy();
  expect(document.title).toBe(title + ' | Saumya Solar');
  expect(screen.queryByRole('alert')).toBeNull();
  expect(screen.queryByRole('link', { name: 'Request a Quote / Survey' })).toBeNull();
  const related = screen.getByRole('main').querySelector<HTMLAnchorElement>('a[href="' + relatedPath + '"]');
  expect(related?.textContent).toBe(relatedTitle);
  act(() => related?.click());
  expect(await screen.findByRole('heading', { level: 1, name: relatedTitle })).toBeTruthy();
  expect(window.location.pathname).toBe(relatedPath);
  expect(vi.mocked(marketplaceApi).mock.calls.every(([endpoint]) => endpoint === '/api/v1/marketplace/storefront')).toBe(true);
});

it('opens About and the dedicated quote and survey page publicly and sends enquiries to the selected seller', async () => {
  authenticate();
  vi.mocked(marketplaceApi).mockImplementation(async path =>
    path === '/api/v1/marketplace/storefront' ? { slug: 'solar', name: 'Solar Vendor' } : {});
  window.history.replaceState({}, '', '/about');
  render(<AppRouter />);
  expect(await screen.findByRole('heading', { level: 1, name: 'About' })).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'What goes into a solar system?' })).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Before requesting a quote' })).toBeTruthy();
  const about = screen.getByRole('main');
  expect(about.querySelector('a[href="/solar-technology"]')).toBeTruthy();
  expect(about.querySelector('a[href="/mounting-structures"]')).toBeTruthy();
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.startsWith('/api/v1/customer/'))).toBe(false);
  fireEvent.click(screen.getByRole('main').querySelector('a[href="/request-quote"]')!);
  expect(await screen.findByRole('heading', { level: 1, name: 'Request a Quote / Survey' })).toBeTruthy();
  expect(await screen.findByText('Vendor: Solar Vendor')).toBeTruthy();
  expect((screen.getByLabelText('What do you need?') as HTMLSelectElement).value).toBe('Get a Quotation');
  expect(screen.queryByRole('link', { name: 'Contact Us' })).toBeNull();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  fireEvent.change(screen.getByLabelText('What do you need?'), { target: { value: 'General Enquiry' } });
  fireEvent.change(screen.getByLabelText('Your name'), { target: { value: 'Asha' } });
  fireEvent.change(screen.getByLabelText('Email address'), { target: { value: 'asha@example.test' } });
  fireEvent.change(screen.getByLabelText('Your question'), { target: { value: 'Can you help me choose a panel?' } });
  fireEvent.click(screen.getByLabelText(/I agree to share/));
  fireEvent.click(screen.getByRole('button', { name: 'Send enquiry' }));
  await screen.findByText('Your enquiry has been sent to this vendor.');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/solar/enquiries', 'POST',
    expect.objectContaining({ message: 'Can you help me choose a panel?', requestType:'GENERAL_ENQUIRY', consent: true }));
});


it('opens Customer sign-in for a quotation email and loads only its authorized target after sign-in',async()=>{
 authenticate();
 window.history.replaceState({},'','/customer/quotations?quotation=42');
 vi.mocked(marketplaceApi).mockImplementation(async path=>{
  if(path==='/api/v1/customer/quotations/42')return {id:42,status:'OPEN',revisions:[]};
  if(path==='/api/v1/marketplace/storefront')return {id:7,slug:'solar',name:'Solar Vendor',active:true};
  return {};
 });
 const view=render(<AppRouter/>);
 expect(screen.getByRole('form',{name:'Sign in'})).toBeTruthy();
 expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/quotations/42');
 fireEvent.change(screen.getByLabelText('Email or username'),{target:{value:'actor@example.test'}});
 fireEvent.change(screen.getByLabelText('Password'),{target:{value:'test-password'}});
 vi.mocked(signIn).mockImplementationOnce(async()=>{authenticate('CUSTOMER');view.rerender(<AppRouter/>);});
 fireEvent.click(screen.getByRole('button',{name:'Sign in securely'}));
 expect(await screen.findByRole('heading',{name:'Quotation #42'})).toBeTruthy();
 expect(window.location.search).toBe('?quotation=42');
 expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/quotations/42');
 expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/quotations');
});

it('opens vendor sign-in for an enquiry email without mounting the vendor app',()=>{
 authenticate();
 window.history.replaceState({},'','/vendor/enquiries?request=42');
 render(<AppRouter/>);
 expect(screen.getByRole('form',{name:'Vendor sign in'})).toBeTruthy();
 expect(screen.queryByText('Vendor POS surface')).toBeNull();
 expect(window.location.search).toBe('?request=42');
});


it('keeps a safe customer request destination through registration and email verification',async()=>{
 authenticate();
 window.history.replaceState({},'','/customer/dashboard?request=42');
 vi.mocked(signIn).mockResolvedValueOnce();
 const view=render(<AppRouter/>);
 fireEvent.click(screen.getByRole('button',{name:'Create a customer account'}));
 fireEvent.change(screen.getByLabelText('Email address'),{target:{value:'buyer@example.test'}});
 fireEvent.change(screen.getByLabelText('Password'),{target:{value:'registration-password'}});
 fireEvent.click(screen.getByRole('button',{name:'Create account'}));
 await screen.findByText(/We sent a verification link/);
 expect(sessionStorage.getItem(requestSignupReturnKey)).toBe('/customer/dashboard?request=42');

 view.unmount();
 window.history.replaceState({},'','/verify-email?token=test-token');
 vi.mocked(verifyCustomerEmail).mockResolvedValueOnce();
 render(<AppRouter/>);
 await screen.findByRole('heading',{name:'Email verified'});
 expect(screen.getByRole('link',{name:'Return to sign in'}).getAttribute('href')).toBe('/customer/dashboard?request=42');
});

it('does not use an external URL as a verification return destination',async()=>{
 authenticate();
 sessionStorage.setItem(requestSignupReturnKey,'//external.example/customer/dashboard?request=42');
 window.history.replaceState({},'','/verify-email?token=test-token');
 vi.mocked(verifyCustomerEmail).mockResolvedValueOnce();
 render(<AppRouter/>);
 await screen.findByRole('heading',{name:'Email verified'});
 expect(screen.getByRole('link',{name:'Return to sign in'}).getAttribute('href')).toBe('/');
});
