import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import Marketplace from './Marketplace';
import { marketplaceApi, MarketplaceError } from './marketplaceApi';
vi.mock('./marketplaceApi', async original => ({ ...await original<typeof import('./marketplaceApi')>(), marketplaceApi: vi.fn() }));
const { sessionContext } = vi.hoisted(() => ({ sessionContext: { customer: true } }));
vi.mock('./session',()=>({useSession:()=>({status:'authenticated',loading:false,refreshing:false,account:sessionContext.customer?{username:'customer@test.local',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',availableActorTypes:['CUSTOMER']}:null,error:null}),signOut:vi.fn(),switchActorContext:vi.fn()}));
const products = [{ id: 1, sku: 'P1', name: 'Solar Panel', price: 100, taxRate: 10, inStock: true }];
const gate = 'Online payment is not configured. No paid order was created.';
const cart = { id: 'cart-a', vendorSlug: 'vendor-1', vendorName: 'Vendor A', items: [{ productId: 1, name: 'Solar Panel', quantity: 1, unitPrice: 100, tax: 10, total: 110, available: true }], total: 110, checkoutAvailable: false, message: gate };
beforeEach(() => { sessionContext.customer = true; window.history.replaceState({}, '', '/vendors/vendor-1/products'); });
function visitMarketplace(path:string){window.history.pushState({},'',path);fireEvent(window,new PopStateEvent('popstate'));}
afterEach(() => { cleanup(); vi.resetAllMocks(); window.history.replaceState({}, '', '/vendors/vendor-1/products'); });
function publicResult(path:string,source=products){
 if(path==='/api/v1/marketplace/storefront')return {slug:'vendor-1',name:'Vendor A storefront',id:1,active:true};
 const params=new URL(path,'http://localhost').searchParams;
 const typed=source as (typeof products[number]&{categoryId?:number;categoryName?:string})[];
 let items=typed.filter(p=>`${p.name} ${p.sku}`.toLowerCase().includes((params.get('q')??'').toLowerCase())&&(!params.has('category')||params.get('category')==='all'||String(p.categoryId??'other')===params.get('category'))&&(params.get('inStock')!=='true'||p.inStock));
 items=[...items].sort((a,b)=>params.get('sort')==='price-high'?b.price-a.price:params.get('sort')==='price-low'?a.price-b.price:a.name.localeCompare(b.name));
 const categories=Array.from(new Set(typed.map(p=>String(p.categoryId??'other')))).map(id=>({id,name:typed.find(p=>String(p.categoryId??'other')===id)?.categoryName??'Other',count:typed.filter(p=>String(p.categoryId??'other')===id).length}));
 const page=Number(params.get('page')??0),size=Number(params.get('size')??24);
 return {items:items.slice(page*size,(page+1)*size),page,size,totalElements:items.length,totalPages:Math.ceil(items.length/size),catalogueTotal:source.length,categories,vendorSlug:'vendor-1',vendorName:'Vendor A storefront'};
}
it.each([
  ['/customer/cart', 'Cart', 'Cart'],
  ['/customer/reserved-cart', 'Checkout', 'Reserve your vendor cart'],
  ['/customer/saved-carts', 'Saved Vendor Carts', 'Saved vendor carts'],
  ['/customer/profile', 'My Profile', 'My customer profile'],
  ['/customer/purchases', 'Your Purchases', 'My orders'],
  ['/customer/quotations', 'My Quotations', 'My solar quotations'],
  ['/customer/installations', 'My Installations', 'My solar installations'],
  ['/customer/service-requests', 'Service & Support', 'Service & support'],
  ['/customer/returns', 'Online Returns', 'Online order returns'],
  ['/customer/warranties', 'My Warranties', 'My warranties'],
  ['/customer/warranty-claims', 'Warranty Claims', 'Warranty claims'],
  ['/customer/service-visits', 'Engineer Visits', 'My engineer visits'],
])('uses a single page title at %s', async (path, title, formerTitle) => {
  window.history.replaceState({}, '', path);
  vi.mocked(marketplaceApi).mockImplementation(async endpoint => {
    if (endpoint === '/api/v1/customer/cart') return cart;
    if (endpoint === '/api/v1/customer/profile') return { displayName: 'Solar Customer' };
    if (endpoint === '/api/v1/customer/online-returns') return { eligibleOrders: [], returns: [] };
    return endpoint.startsWith('/api/v1/customer/') ? [] : publicResult(endpoint);
  });
  const { container } = render(<Marketplace />);
  await screen.findByRole('heading', { name: title, level: 1 });
  expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
  expect(within(screen.getByRole('main')).queryByRole('heading', { name: formerTitle })).toBeNull();
  expect(container.querySelector('.workspace-page-group')).toBeNull();
  const breadcrumb = screen.getByRole('navigation', { name: 'Breadcrumb' });
  expect(within(breadcrumb).getAllByText(title)).toHaveLength(1);
});

it('browses only the platform-selected public storefront without a customer account', async () => {
  sessionContext.customer = false;
  vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path));
  render(<Marketplace />); await screen.findByText('Solar Panel');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/storefront');
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].startsWith('/api/v1/marketplace/directory'))).toBe(false);
  expect(screen.queryByRole('link',{name:'Vendors'})).toBeNull();
  visitMarketplace('/shop');
  await waitFor(()=>expect(window.location.pathname).toBe('/vendors/vendor-1/products'));
  expect(screen.getByRole('heading',{name:'Solar Products'})).toBeTruthy();
});
it('combines the vendor brand and category filters in the public catalogue request', async () => {
  const catalogue = [{ ...products[0], categoryId: 1, categoryName: 'Panels' }];
  vi.mocked(marketplaceApi).mockImplementation(async path => ({ ...publicResult(path, catalogue), brands: ['Solar Works'] }));
  render(<Marketplace />);
  await screen.findByRole('option', { name: 'Solar Works' });
  screen.getByText('Browse by category', { selector: 'summary' }).closest('details')!.open = true;
  fireEvent.click(within(screen.getByRole('navigation', { name: 'Product categories' })).getByRole('button', { name: /Panels/ }));
  fireEvent.change(screen.getByLabelText('Filter by brand'), { target: { value: 'Solar Works' } });
  await waitFor(() => expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/marketplace/vendors/vendor-1/catalogue?q=&category=1&sort=name&inStock=false&page=0&size=24&brand=Solar+Works'));
});

it('rejects a POS-only vendor storefront path without requesting its catalogue', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/vendors/pos-only/products/99');
  vi.mocked(marketplaceApi).mockImplementation(async path=>publicResult(path));
  render(<Marketplace />);
  expect(await screen.findByRole('heading', { name: 'Storefront not found' })).toBeTruthy();
  expect(window.location.pathname).toBe('/vendors/pos-only/products/99');
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path])=>path.includes('/catalogue'))).toBe(false);
});

it('loads the dedicated solar packages URL for a guest without requesting the product catalogue', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/packages') ? [] : publicResult(path));
  render(<Marketplace />);
  expect(await screen.findByText('This vendor has no published solar packages.')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Solar packages', level: 1 })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.includes('/catalogue') || path.startsWith('/api/v1/customer/'))).toBe(false);
});

it('shows the same solar package detail layout to guests without exposing cart actions', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages/1');
  const pkg = {
    id: 1, sku: 'SOL-HOME-BUNDLE-3KW-ON', name: 'Home bundle',
    systemType: 'ON_GRID', batteryIncluded: false, systemCapacityKw: 3,
    packagePrice: 125000, taxRate: 5, inStock: true, version: 1, items: [],
  };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages/1') return pkg;
    return publicResult(path);
  });
  render(<Marketplace />);
  await screen.findByRole('heading', { name: 'Home bundle' });
  const tabs = screen.getByRole('tablist', { name: 'Solar package information' });
  const sharedDetailsCard = tabs.closest('.solar-package-detail-sections');
  expect(sharedDetailsCard).not.toBeNull();
  expect(tabs.nextElementSibling).toBe(sharedDetailsCard?.querySelector('.solar-package-tab-content'));
  expect(sharedDetailsCard?.querySelector('.solar-package-tab-panel')).toBeNull();
  expect(within(tabs).getByRole('tab', { name: 'System overview' }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByRole('heading', { name: 'System overview' })).toBeTruthy();
  fireEvent.click(within(tabs).getByRole('tab', { name: "What's in the package" }));
  expect(screen.getByRole('heading', { name: "What's in the package" })).toBeTruthy();
  expect(screen.getByText('Component details have not been provided for this package.')).toBeTruthy();
  fireEvent.click(within(tabs).getByRole('tab', { name: 'Engineering details' }));
  expect(screen.getByRole('heading', { name: 'Engineering details' })).toBeTruthy();
  expect(screen.getByText('Engineering specifications have not been provided for this package.')).toBeTruthy();
  fireEvent.click(within(tabs).getByRole('tab', { name: 'Peace of mind' }));
  expect(screen.getByRole('heading', { name: 'Peace of mind' })).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Warranty' })).toBeTruthy();
  expect(screen.getByRole('region', { name: 'Purchase options' })).toBeTruthy();
  expect(screen.getByText(/Sign in with a global customer account/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Add to Cart' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Buy Now' })).toBeNull();
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.startsWith('/api/v1/customer/'))).toBe(false);
});

it('opens vendor packages and opens the vendor enquiry with prefilled customer details', async () => {
  const pkg = {
    id: 1, sku: 'SOL-HOME-BUNDLE-3KW-ON', name: 'Home bundle',
    systemType: 'ON_GRID', batteryIncluded: false, systemCapacityKw: 3,
    packagePrice: 125000, taxRate: 5, inStock: true, version: 1, items: [],
  };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages') return [pkg];
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages/1') return pkg;
    if (path.endsWith('/profile')) return { displayName: 'Asha' };
    if (path === '/api/v1/customer/cart') return cart;
    return publicResult(path);
  });
  render(<Marketplace />);
  fireEvent.click(await screen.findByRole('link', { name: 'Solar Packages' }));
  await screen.findByRole('heading', { name: 'Home bundle' });
  expect(window.location.pathname).toBe('/vendors/vendor-1/solar-packages');
  expect(screen.queryByText('Solar Panel')).toBeNull();
  expect(screen.queryByText('Package price: ₹1,25,000.00')).toBeNull();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  fireEvent.click(screen.getByRole('link', { name: 'View details' }));
  expect(window.location.pathname).toBe('/vendors/vendor-1/solar-packages/1');
  await screen.findByRole('region', { name: 'Solar package details' });
  expect(screen.getByText('Package price: ₹1,25,000.00 + 5% tax')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'System overview' })).toBeTruthy();
  const detailTabs = screen.getByRole('tablist', { name: 'Solar package information' });
  fireEvent.click(within(detailTabs).getByRole('tab', { name: "What's in the package" }));
  expect(screen.getByRole('heading', { name: "What's in the package" })).toBeTruthy();
  fireEvent.click(within(detailTabs).getByRole('tab', { name: 'Engineering details' }));
  expect(screen.getByRole('heading', { name: 'Engineering details' })).toBeTruthy();
  fireEvent.click(within(detailTabs).getByRole('tab', { name: 'Peace of mind' }));
  expect(screen.getByRole('heading', { name: 'Peace of mind' })).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Warranty' })).toBeTruthy();
  expect(screen.getByRole('region', { name: 'Purchase options' })).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Add to Cart' })).toBeTruthy();
  expect(screen.getByRole('button', { name: 'Buy Now' })).toBeTruthy();
  fireEvent.click(screen.getByRole('link', { name: 'Ask this vendor about this package' }));
  expect(window.location.pathname).toBe('/request-quote');
  expect(await screen.findByRole('heading', { level: 1, name: 'Request a Quote / Survey' })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(screen.queryByRole('region', { name: 'Solar packages' })).toBeNull();
  await waitFor(() => expect((screen.getByLabelText('Your name') as HTMLInputElement).value).toBe('Asha'));
  expect((screen.getByLabelText('Email address') as HTMLInputElement).value).toBe('customer@test.local');
  fireEvent.change(screen.getByLabelText('What do you need?'), { target: { value: 'Request a Site Survey' } });
  fireEvent.change(screen.getByLabelText('Your question'), { target: { value: 'Please call tomorrow.' } });
  fireEvent.click(screen.getByLabelText(/I agree to share/));
  fireEvent.click(screen.getByRole('button', { name: 'Send enquiry' }));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/enquiries', 'POST',
    expect.objectContaining({ message: 'Please call tomorrow.', requestType:'SITE_SURVEY', packageId:1, consent: true, linkToAccount: false })));
});

it('moves from cart to address, payment and confirmation using the existing APIs', async () => {
  const order={id:'order-1',vendorName:'Vendor A',status:'DRAFT',expiresAt:'2099-01-01T00:00:00Z',
    total:110,items:cart.items,message:'Do not display provider internals'};
  let reserved=false;
  let paid=false;
  const payment={orderId:order.id,attemptId:'attempt-1',amount:110,paymentAvailable:true,checkoutUrl:null,
    mockEnabled:true,merchantAccount:'mock-vendor-1',message:'Local test simulation'};
  const base='/api/v1/customer/checkout/drafts';
  vi.mocked(marketplaceApi).mockImplementation(async(path,method)=>{
    if(path==='/api/v1/customer/cart')return paid?{...cart,items:[],id:null}:cart;
    if(path==='/api/v1/customer/cart/quote')return cart;
    if(path===base&&method==='POST'){reserved=true;return order;}
    if(path===base)return reserved?[order]:[];
    if(path===base+'/order-1/payment')return {...payment,state:method==='POST'?'PENDING':'NOT_STARTED'};
    if(path===base+'/order-1/payment/confirm'){paid=true;return {...payment,state:'CONFIRMED'};}
    return publicResult(path);
  });
  window.history.replaceState({},'','/customer/cart');
  render(<Marketplace/>);
  fireEvent.click(await screen.findByRole('button',{name:'Continue to address'}));
  const address=await screen.findByLabelText('Delivery address');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/quote','POST',{});
  fireEvent.change(address,{target:{value:'12 Solar Park\n411001'}});
  fireEvent.click(screen.getByRole('button',{name:'Continue to payment'}));
  fireEvent.click(await screen.findByRole('button',{name:'Pay with UPI'}));
  expect(marketplaceApi).toHaveBeenCalledWith(base,'POST',{expectedCartId:'cart-a',deliveryAddress:'12 Solar Park\n411001'},expect.any(String));
  expect(screen.queryByText(/mock-vendor|local test simulation/i)).toBeNull();
  expect(marketplaceApi).toHaveBeenCalledWith(base+'/order-1/payment','POST',{method:'UPI'});
  expect(await screen.findByRole('heading',{name:'Order confirmed'})).toBeTruthy();
  expect(screen.getByRole('link',{name:'View your purchases'}).getAttribute('href')).toBe('/customer/purchases');
  expect(window.location.search).toBe('?reservation=order-1');
});
it('keeps unrelated product buttons enabled while one cart write is pending and confirms success', async () => {
  const catalogue = [...products, { id: 2, sku: 'INV', name: 'Solar Inverter', price: 250, taxRate: 10, inStock: true }];
  let finishWrite: ((value: typeof cart) => void) | undefined;
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/items') return new Promise<typeof cart>(resolve => { finishWrite = resolve; });
    return publicResult(path, catalogue);
  });
  render(<Marketplace />);
  const panelHeading = await screen.findByRole('heading', { name: 'Solar Panel' });
  const inverterHeading = await screen.findByRole('heading', { name: 'Solar Inverter' });
  const addPanel = within(panelHeading.closest('li')!).getByRole('button', { name: 'Add to Cart' });
  const addInverter = within(inverterHeading.closest('li')!).getByRole('button', { name: 'Add to Cart' });
  fireEvent.click(addPanel);
  await waitFor(() => expect(addPanel.getAttribute('aria-busy')).toBe('true'));
  expect((addInverter as HTMLButtonElement).disabled).toBe(false);
  expect((addPanel as HTMLButtonElement).disabled).toBe(true);
  expect(addPanel.getAttribute('aria-label')).toBe('Add to Cart');
  expect(addPanel.textContent).toBe('Add to Cart');
  expect(finishWrite).toBeDefined();
  finishWrite!(cart);
  await screen.findByText('Cart updated: 1 × Solar Panel.');
  expect(screen.getByRole('link', { name: 'View Cart' })).toBeTruthy();
  expect((addPanel as HTMLButtonElement).disabled).toBe(false);
});
it('does not expose a customer cart-switch action when the public seller changes', async () => {
  const original = { ...cart, id: 'cart-b', vendorSlug: 'vendor-2', vendorName: 'Previous Seller' };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/items') throw new MarketplaceError(409);
    if (path === '/api/v1/customer/cart') return original;
    return publicResult(path);
  });
  render(<Marketplace />); fireEvent.click(await screen.findByRole('button', { name: 'Add to Cart' }));
  await screen.findByRole('alert');
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByText('Confirm vendor switch')).toBeNull();
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].endsWith('/switch'))).toBe(false);
});
it('explains customer authorization failures without clearing a cart', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => { if (path.startsWith('/api/v1/customer/')) throw new MarketplaceError(403); return publicResult(path); });
  window.history.replaceState({},'','/customer/cart');render(<Marketplace />);
  await screen.findByText(/Staff credentials are separate/);
  expect(screen.queryByRole('dialog')).toBeNull();
});
it('reports changed stock at preview rather than claiming an order was completed', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => { if (path.endsWith('/quote')) throw new MarketplaceError(409); return path.startsWith('/api/v1/customer/') ? cart : publicResult(path); });
  window.history.replaceState({},'','/customer/cart');render(<Marketplace />); await screen.findByText('Continue to address');
  fireEvent.click(screen.getByText('Continue to address')); await screen.findByText(/A cart item is unavailable/);
  expect(screen.getByRole('complementary', { name: 'Order summary' })).toBeTruthy();
});
it('loads own archived carts and requires confirmation before restoring', async () => {
  const archived = { ...cart, id: 'saved-cart', vendorName: 'Saved Vendor' };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/history') return [archived];
    return path.startsWith('/api/v1/customer/') ? cart : publicResult(path);
  });
  window.history.replaceState({},'','/customer/saved-carts');render(<Marketplace />); fireEvent.click(await screen.findByText('Load archived carts'));
  const trigger = await screen.findByRole('button', { name: 'Restore Saved Vendor cart' });
  trigger.focus();
  fireEvent.click(trigger);
  await screen.findByRole('dialog', { name: 'Restore archived vendor cart?' });
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Keep active cart' }));
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].endsWith('/restore'))).toBe(false);
  fireEvent.click(screen.getByText('Keep active cart')); expect(screen.queryByRole('dialog')).toBeNull();
  expect(document.activeElement).toBe(trigger);
  fireEvent.click(screen.getByText('Restore Saved Vendor cart')); fireEvent.click(screen.getByText('Confirm cart restore'));
  await screen.findByText(/Archived cart restored with current prices/);
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/restore', 'POST', { archivedCartId: 'saved-cart', expectedCartId: 'cart-a' });
});
it('keeps active cart contents after a stale restore is rejected', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/history') return [{ ...cart, id: 'saved-cart', vendorName: 'Saved Vendor' }];
    if (path === '/api/v1/customer/cart/restore') throw new MarketplaceError(409);
    return path.startsWith('/api/v1/customer/') ? cart : publicResult(path);
  });
  window.history.replaceState({},'','/customer/saved-carts');render(<Marketplace />); fireEvent.click(await screen.findByText('Load archived carts'));
  fireEvent.click(await screen.findByText('Restore Saved Vendor cart')); fireEvent.click(screen.getByText('Confirm cart restore'));
  await screen.findByText(/The cart changed or archived products are unavailable/);
  visitMarketplace('/customer/cart');await screen.findByRole('complementary', { name: 'Order summary' });
  expect(screen.queryByText(/Archived cart restored with current prices/)).toBeNull();
});

it('sorts products by price, filters stock and explains empty searches', async () => {
  const catalogue = [...products, { id: 2, sku: 'INV', name: 'Solar Inverter', price: 250, taxRate: 10, inStock: true }, { id: 3, sku: 'BAT', name: 'Battery', price: 50, taxRate: 10, inStock: false }];
  vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path,catalogue));
  render(<Marketplace/>); await screen.findByText('Solar Panel');
  fireEvent.change(screen.getByLabelText('Sort products'), { target: { value: 'price-high' } });
  const region = within(screen.getByLabelText('Vendor products'));
  await waitFor(()=>expect(within(region.getByRole('list')).getAllByRole('heading', { level: 3 }).map(h => h.textContent)).toEqual(['Solar Inverter', 'Solar Panel', 'Battery']));
  fireEvent.click(screen.getByLabelText('In stock only')); expect(region.queryByText('Battery')).toBeNull();
  fireEvent.change(screen.getByLabelText('Search products'), { target: { value: 'not found' } }); await screen.findByText('No matching products');
  expect(vi.mocked(marketplaceApi).mock.calls.every(call => call[0].startsWith('/api/v1/marketplace/') || (['/api/v1/customer/cart', '/api/v1/customer/profile'].includes(call[0]) && call[1] === undefined))).toBe(true);
});

it('supports public product deep links and adds the selected detail quantity through the existing cart flow', async () => {
  window.history.replaceState({}, '', '/vendors/vendor-1/products/1');
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/products/1') ? { id: 1, vendorSlug: 'vendor-1', vendorName: 'Vendor A', name: 'Solar Panel', sku: 'P1', unitPrice: 100, taxRate: 10, unitTax: 10, unitTotal: 110, inStock: true } : path === '/api/v1/customer/cart/items' ? cart : publicResult(path));
  render(<Marketplace/>); const dialog = await screen.findByRole('dialog'); await within(dialog).findByText('Solar Panel');
  expect(vi.mocked(marketplaceApi).mock.calls.every(call => call[0].startsWith('/api/v1/marketplace/') || (['/api/v1/customer/cart', '/api/v1/customer/profile'].includes(call[0]) && call[1] === undefined))).toBe(true);
  fireEvent.change(within(dialog).getByLabelText('Quantity'), { target: { value: '2' } }); fireEvent.click(within(dialog).getByText('Add to Cart'));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items', 'POST', { productId: 1, quantity: 2 }));
  expect(screen.queryByRole('dialog')).toBeNull(); expect(window.location.search).toBe('');
});


it('takes Buy Now straight to the existing reservation checkout after updating the customer cart', async () => {
  window.history.replaceState({}, '', '/vendors/vendor-1/products/1');
  const detail = { id: 1, vendorSlug: 'vendor-1', vendorName: 'Vendor A', name: 'Solar Panel', sku: 'P1', unitPrice: 100, taxRate: 10, unitTax: 10, unitTotal: 110, inStock: true };
  vi.mocked(marketplaceApi).mockImplementation(async (path, method) => {
    if (path.endsWith('/products/1')) return detail;
    if (path === '/api/v1/customer/cart') return cart;
    if (path === '/api/v1/customer/cart/items' && method === 'POST') return cart;
    return publicResult(path);
  });
  render(<Marketplace />);
  const dialog = await screen.findByRole('dialog');
  await within(dialog).findByText('Solar Panel');
  fireEvent.change(within(dialog).getByLabelText('Quantity'), { target: { value: '2' } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Buy Now' }));
  expect(await screen.findByRole('heading', { name: 'Checkout', level: 1 })).toBeTruthy();
  expect(window.location.pathname).toBe('/customer/reserved-cart');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items', 'POST', { productId: 1, quantity: 2 });
  expect(await screen.findByRole('button', { name: 'Continue to payment' })).toBeTruthy();
});

it('navigates tenant catalogue categories and shows approved offers without modifying the cart', async () => {
 const catalogue = [{ ...products[0], categoryId: 1, categoryName: 'Panels', price: 90, listPrice: 100, discountPercent: 10 }, { id: 2, sku: 'INV', name: 'Inverter', price: 200, taxRate: 0, inStock: true, categoryId: 2, categoryName: 'Inverters' }];
 vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path,catalogue));
 render(<Marketplace/>); await screen.findByText('Solar Panel'); screen.getByText('Browse by category', { selector: 'summary' }).closest('details')!.open = true; const navigation = within(screen.getByRole('navigation', { name: 'Product categories' }));
 expect(screen.getByText('10% approved offer')).toBeTruthy(); fireEvent.click(navigation.getByRole('button', { name: /Inverters/ }));
 expect(screen.queryByText('Solar Panel')).toBeNull(); expect(await screen.findByText('Inverter')).toBeTruthy();
 fireEvent.click(screen.getByRole('button', { name: 'Clear filters' })); await screen.findByText('Solar Panel');
 expect(vi.mocked(marketplaceApi).mock.calls.every(call => call[0].startsWith('/api/v1/marketplace/') || (['/api/v1/customer/cart', '/api/v1/customer/profile'].includes(call[0]) && call[1] === undefined))).toBe(true);
});

it('edits a cart using its owning vendor rather than the currently browsed storefront',async()=>{
 window.history.replaceState({},'','/customer/cart');vi.mocked(marketplaceApi).mockImplementation(async(path,_method,body)=>path==='/api/v1/customer/cart'?cart:path==='/api/v1/customer/cart/items'?{...cart,items:[{...cart.items[0],quantity:(body as {quantity:number}).quantity}],total:220}:publicResult(path));render(<Marketplace/>);await screen.findByLabelText('Increase quantity');fireEvent.click(screen.getByLabelText('Increase quantity'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:2}));expect(screen.queryByRole('dialog')).toBeNull();
});
it('retries an unknown cart increment as the same absolute quantity',async()=>{
 let attempts=0;vi.mocked(marketplaceApi).mockImplementation(async path=>{if(path==='/api/v1/customer/cart')return cart;if(path==='/api/v1/customer/cart/items'){if(++attempts===1)throw new Error('Lost response');return {...cart,items:[{...cart.items[0],quantity:2}],total:220};}return publicResult(path);});window.history.replaceState({},'','/customer/cart');render(<Marketplace/>);await screen.findByLabelText('Increase quantity');fireEvent.click(screen.getByLabelText('Increase quantity'));await screen.findByRole('alert');fireEvent.click(screen.getByLabelText('Increase quantity'));await waitFor(()=>expect(attempts).toBe(2));const commands=vi.mocked(marketplaceApi).mock.calls.filter(call=>call[0]==='/api/v1/customer/cart/items');expect(commands[0][2]).toEqual(commands[1][2]);
});
it('allows reducing an unavailable stock quantity and validates direct quantity edits',async()=>{
 const unavailable={...cart,items:[{...cart.items[0],quantity:3,available:false}]};vi.mocked(marketplaceApi).mockImplementation(async path=>path==='/api/v1/customer/cart'?unavailable:path==='/api/v1/customer/cart/items'?cart:publicResult(path));window.history.replaceState({},'','/customer/cart');render(<Marketplace/>);await screen.findByLabelText('Decrease quantity');fireEvent.click(screen.getByLabelText('Decrease quantity'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:2}));fireEvent.change(screen.getByLabelText('Quantity'),{target:{value:'0'}});expect((screen.getByRole('button', { name: 'Update quantity' }) as HTMLButtonElement).disabled).toBe(true);fireEvent.change(screen.getByLabelText('Quantity'),{target:{value:'5'}});fireEvent.click(screen.getByLabelText('Increase quantity'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:6}));
});

it('requires saving quantity edits before starting checkout',async()=>{
 vi.mocked(marketplaceApi).mockImplementation(async path=>path.startsWith('/api/v1/customer/')?cart:publicResult(path));
 window.history.replaceState({},'','/customer/cart');
 render(<Marketplace/>);
 const proceed=await screen.findByRole('button',{name:'Continue to address'}) as HTMLButtonElement;
 const customerCart=screen.getByRole('region',{name:'Customer cart'});
 const quantity=within(customerCart).getByRole('spinbutton',{name:'Quantity'}) as HTMLInputElement;
 expect(proceed.disabled).toBe(false);
 fireEvent.change(quantity,{target:{value:'2'}});
 await waitFor(()=>{
  expect(quantity.value).toBe('2');
  expect(proceed.disabled).toBe(true);
 });
 expect(screen.getByText('Save your quantity changes before continuing.')).toBeTruthy();
 expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/cart/quote','POST',{});
});

it('pages a bounded server catalogue and resets to page zero for new search',async()=>{
 const many=Array.from({length:26},(_,index)=>({id:index+1,sku:`P${index+1}`,name:`Panel ${String(index+1).padStart(2,'0')}`,price:100,taxRate:10,inStock:true}));
 vi.mocked(marketplaceApi).mockImplementation(async path=>publicResult(path,many));render(<Marketplace/>);await screen.findByText('Panel 01');expect(screen.queryByText('Panel 25')).toBeNull();fireEvent.click(screen.getByText('Next products'));await screen.findByText('Panel 25');expect(screen.queryByText('Panel 01')).toBeNull();expect(screen.getByText('Page 2 of 2')).toBeTruthy();
 fireEvent.change(screen.getByLabelText('Search products'),{target:{value:'Panel 01'}});await screen.findByText('Panel 01');expect(within(screen.getByRole('navigation',{name:'Catalogue pages'})).getByText('Page 1 of 1')).toBeTruthy();expect(vi.mocked(marketplaceApi).mock.calls.some(([path])=>path.includes('page=0')&&path.includes('q=Panel+01')&&path.includes('size=24'))).toBe(true);
});
it('ignores stale catalogue responses after another filter is selected',async()=>{
 let finish!:(value:ReturnType<typeof publicResult>)=>void;
 vi.mocked(marketplaceApi).mockImplementation(async path=>{const params=new URL(path,'http://localhost').searchParams;if(params.get('sort')==='price-high'&&params.get('inStock')==='false')return new Promise(resolve=>{finish=resolve;});return publicResult(path);});
 render(<Marketplace/>);await screen.findByText('Solar Panel');fireEvent.change(screen.getByLabelText('Sort products'),{target:{value:'price-high'}});await waitFor(()=>expect(finish).toBeTruthy());fireEvent.click(screen.getByLabelText('In stock only'));await screen.findByText('Solar Panel');finish(publicResult('/catalogue',[{...products[0],name:'Stale product'}]));await waitFor(()=>expect(screen.queryByText('Stale product')).toBeNull());expect(screen.getByText('Solar Panel')).toBeTruthy();
});
it('preserves cart contents when catalogue refresh fails and allows a read-only retry',async()=>{
 let failed=false;
 vi.mocked(marketplaceApi).mockImplementation(async path=>{if(path==='/api/v1/customer/cart/items')return cart;if(path.includes('/catalogue?')&&failed)throw new Error('Offline');return publicResult(path);});render(<Marketplace/>);fireEvent.click(await screen.findByRole('button', { name: 'Add to Cart' }));visitMarketplace('/customer/cart');await screen.findByRole('complementary', { name: 'Order summary' });visitMarketplace('/vendors/vendor-1/products');await screen.findByText('Solar Panel');failed=true;fireEvent.change(screen.getByLabelText('Sort products'),{target:{value:'price-low'}});await screen.findByText('Retry catalogue');expect(screen.queryByText(/Order summary/)).toBeNull();expect(screen.queryByRole('button', { name: 'Add to Cart' })).toBeNull();failed=false;fireEvent.click(screen.getByText('Retry catalogue'));await screen.findByRole('button', { name: 'Add to Cart' });visitMarketplace('/customer/cart');await screen.findByRole('complementary', { name: 'Order summary' });
});

it('shows an unavailable page for a valid but unselected vendor slug',async()=>{
 sessionContext.customer=false;
 vi.mocked(marketplaceApi).mockImplementation(async path=>publicResult(path));
 window.history.replaceState({},'','/vendors/vendor-2/products');
 render(<Marketplace/>);
 expect(await screen.findByRole('heading',{name:'Storefront not found'})).toBeTruthy();
 expect(window.location.pathname).toBe('/vendors/vendor-2/products');
 expect(vi.mocked(marketplaceApi).mock.calls.some(([path])=>path.includes('/catalogue'))).toBe(false);
});

it('tracks checkout progress from the cart through to review', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => path.startsWith('/api/v1/customer/') ? cart : publicResult(path));
  render(<Marketplace />); await screen.findByText('Solar Panel');
  expect(screen.queryByRole('list', { name: 'Shopping steps' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Add to Cart' }));visitMarketplace('/customer/cart');
  const current = () => screen.getByRole('list', { name: 'Shopping steps' }).querySelector('[aria-current="step"]')?.textContent ?? '';
  await waitFor(() => expect(current()).toContain('Cart'));
});

it('navigates from the sidebar cart to the solar home without remounting the storefront session', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => path === '/api/v1/customer/cart' ? cart : publicResult(path));
  render(<Marketplace />);
  await screen.findByText('Solar Panel');
  const header = within(screen.getByRole('banner'));
  expect(header.queryByRole('link', { name: /^Cart/ })).toBeNull();
  expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/cart');
  const sidebar = within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  expect(sidebar.getByRole('button', { name: 'Cart' }).getAttribute('aria-expanded')).toBe('true');
  expect(fireEvent.click(sidebar.getByRole('link', { name: 'Cart' }))).toBe(false);
  expect(await screen.findByRole('region', { name: 'Customer cart' })).toBeTruthy();
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart'));
  expect(fireEvent.click(screen.getByRole('link', { name: 'Saumya Solar ENERGY FOR A BRIGHTER TOMORROW home' }))).toBe(false);
  expect(await screen.findByRole('heading', { name: 'Make more of every sunrise.' })).toBeTruthy();
  expect(header.getByRole('link', { name: 'Cart' }).getAttribute('href')).toBe('/customer/cart');
  expect(vi.mocked(marketplaceApi).mock.calls.filter(([path]) => path === '/api/v1/marketplace/storefront')).toHaveLength(1);
});

it('opens the catalogue from packages and keeps search available on the page', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/packages') ? [] : publicResult(path));
  render(<Marketplace />);
  await screen.findByRole('heading', { name: 'Solar packages' });
  screen.getByText('☰ Menu').closest('details')!.open = true;
  const menu = within(screen.getByRole('navigation', { name: 'Main navigation' }));
  expect(menu.queryByRole('link', { name: 'Search products' })).toBeNull();
  expect(fireEvent.click(menu.getByRole('link', { name: 'Products' }))).toBe(false);
  expect(await screen.findByRole('textbox', { name: 'Search products' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: 'Go to' })).toBeNull();
});

it('updates the header immediately when the customer saves a display name', async () => {
  window.history.replaceState({}, '', '/customer/profile');
  vi.mocked(marketplaceApi).mockImplementation(async (path, method) => {
    if (path === '/api/v1/customer/profile') {
      return { id: 1, displayName: method === 'PUT' ? 'Asha Rao' : null, email: 'customer@test.local' };
    }
    return publicResult(path);
  });
  render(<Marketplace />);
  const name = await screen.findByRole('textbox', { name: 'Display name' });
  const header = screen.getByLabelText('Active actor context');
  expect(header.textContent).toBe('Hi, Customer');
  fireEvent.change(name, { target: { value: 'Asha Rao' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save profile' }));
  await waitFor(() => expect(header.textContent).toBe('Hi, Asha Rao · Customer'));
});


it('keeps solar package cards compact and shows package specifications only after View details', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  const pkg = {
    id: 961001, sku: 'SOL-TATA-3KW-ON', name: 'Tata Power Solar 3 kW On-Grid Solar Package',
    brand: 'Tata Power Solar', systemType: 'ON_GRID', batteryIncluded: false,
    warrantySummary: 'Module and inverter warranties follow their supplied model-specific certificates.',
    technicalSpecifications: 'PV array 6 x 550Wp = 3.3kWp. 3kW single-phase grid inverter.',
    description: 'Indicative package description.', systemCapacityKw: 3,
    packagePrice: 198500, taxRate: 5, inStock: true,
    image: { url: '/api/v1/marketplace/vendors/vendor-1/products/951001/images/demo-image', altText: 'Representative N-type rooftop PV module' },
    items: [{ productId: 951001, sku: 'SOL-TATA-PANEL-550', name: 'Tata Power Solar 550Wp N-Type TOPCon Solar Module', quantity: 6, componentRole: 'PANEL' }]
  };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages') return [pkg];
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages/961001') return pkg;
    return publicResult(path);
  });
  render(<Marketplace />);

  const cardHeading = await screen.findByRole('heading', { name: pkg.name, level: 3 });
  const card = cardHeading.closest('li');
  expect(card).not.toBeNull();
  expect(within(card!).getByRole('img', { name: 'Representative N-type rooftop PV module' }).getAttribute('src')).toBe(pkg.image.url);
  expect(within(card!).getByRole('link', { name: 'View details' })).toBeTruthy();
  expect(within(card!).queryByText('Tata Power Solar · On-Grid')).toBeNull();
  expect(within(card!).queryByText('3 kW system · No battery')).toBeNull();
  expect(within(card!).queryByText(/Package price:/)).toBeNull();
  expect(within(card!).queryByText(/Required components currently available/)).toBeNull();
  expect(within(card!).queryByText(pkg.description)).toBeNull();
  expect(within(card!).queryByText('Package components and specifications')).toBeNull();
  expect(within(card!).queryByText(pkg.technicalSpecifications)).toBeNull();
  expect(within(card!).queryByText(pkg.warrantySummary)).toBeNull();
  expect(within(card!).queryByRole('link', { name: /Ask this vendor about/ })).toBeNull();

  fireEvent.click(within(card!).getByRole('link', { name: 'View details' }));
  expect(window.location.pathname).toBe('/vendors/vendor-1/solar-packages/961001');
  await screen.findByRole('heading', { name: pkg.name, level: 1 });
  expect(screen.getByText('Tata Power Solar', { exact: true })).toBeTruthy();
  expect(screen.getByText('On-Grid system')).toBeTruthy();
  expect(screen.getByText('3 kW capacity')).toBeTruthy();
  expect(screen.getByText('Not included', { exact: true })).toBeTruthy();
  expect(screen.getByText(/Package price:/)).toBeTruthy();
  expect(screen.getByText('Required components available for one system')).toBeTruthy();
  expect(document.querySelector('.solar-package-description')?.textContent).toBe(pkg.description);
  const detailTabs = screen.getByRole('tablist', { name: 'Solar package information' });
  fireEvent.click(within(detailTabs).getByRole('tab', { name: 'Engineering details' }));
  expect(screen.getByText(/PV array 6 x 550Wp = 3.3kWp/)).toBeTruthy();
  fireEvent.click(within(detailTabs).getByRole('tab', { name: 'Peace of mind' }));
  expect(screen.getByText(pkg.warrantySummary)).toBeTruthy();
  fireEvent.click(within(detailTabs).getByRole('tab', { name: "What's in the package" }));
  expect(screen.getByText('Panel', { exact: true })).toBeTruthy();
  expect(screen.getByText(/Tata Power Solar 550Wp N-Type TOPCon Solar Module/)).toBeTruthy();
  expect(screen.getByRole('link', { name: /Ask this vendor about/ }).getAttribute('href'))
    .toContain('packageSku=SOL-TATA-3KW-ON');
});


it('opens a solar package detail page and adds the selected quantity to the same customer cart', async () => {
  const pkg = {
    id: 961001, sku: 'SOL-TATA-3KW-ON', name: 'Tata Power Solar 3 kW On-Grid Solar Package',
    brand: 'Tata Power Solar', systemType: 'ON_GRID', batteryIncluded: false,
    warrantySummary: 'Model-specific warranties apply.', technicalSpecifications: '6 panels and a 3kW grid inverter.',
    description: 'Configured rooftop system.', systemCapacityKw: 3, packagePrice: 198500, taxRate: 5,
    published: true, inStock: true, version: 2,
    image: { url: '/api/v1/marketplace/vendors/vendor-1/products/951001/images/demo-image', altText: 'Solar panel' },
    items: [{ productId: 951001, sku: 'PANEL-550', name: '550Wp Panel', quantity: 6, componentRole: 'PANEL', unitPrice: 9000, taxRate: 5 }]
  };
  const packageCart = {
    id: 'cart-package', vendorSlug: 'vendor-1', vendorName: 'Vendor A', items: [],
    packages: [{ packageId: pkg.id, sku: pkg.sku, name: pkg.name, brand: pkg.brand, systemType: pkg.systemType,
      batteryIncluded: false, quantity: 2, unitPrice: 198500, taxRate: 5, tax: 19850, total: 416850,
      available: true, packageVersion: 2, warrantySummary: pkg.warrantySummary,
      technicalSpecifications: pkg.technicalSpecifications, description: pkg.description, priceChanged: false,
      components: [{ productId: 951001, sku: 'PANEL-550', name: '550Wp Panel', quantity: 6, componentRole: 'PANEL' }] }],
    total: 416850, checkoutAvailable: false, message: 'Preview does not reserve stock.'
  };
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async (path, method) => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages') return [pkg];
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages/961001') return pkg;
    if (path === '/api/v1/customer/cart/packages' && method === 'POST') return packageCart;
    if (path === '/api/v1/customer/cart') return packageCart;
    return publicResult(path);
  });
  render(<Marketplace />);
  await screen.findByRole('heading', { name: pkg.name });
  fireEvent.click(screen.getByRole('link', { name: 'View details' }));
  expect(window.location.pathname).toBe('/vendors/vendor-1/solar-packages/961001');
  await screen.findByRole('region', { name: 'Solar package details' });
  expect(screen.getByText('On-Grid system')).toBeTruthy();
  const detailTabs = screen.getByRole('tablist', { name: 'Solar package information' });
  fireEvent.click(within(detailTabs).getByRole('tab', { name: 'Engineering details' }));
  expect(screen.getByText('6 panels and a 3kW grid inverter.')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('Quantity'), { target: { value: '2' } });
  fireEvent.click(screen.getByRole('button', { name: 'Add to Cart' }));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/packages', 'POST', { packageId: 961001, quantity: 2 }));
  expect(await screen.findByText(`Cart updated: 2 × ${pkg.name}.`)).toBeTruthy();
  fireEvent.click(screen.getByRole('link', { name: 'View Cart' }));
  const customerCart = await screen.findByRole('region', { name: 'Customer cart' });
  expect(within(customerCart).getByText('Solar Package · ON_GRID')).toBeTruthy();
  expect(within(customerCart).getByText(pkg.name)).toBeTruthy();
  const packageLine = customerCart.querySelector<HTMLElement>('.solar-package-cart-item');
  expect(packageLine).not.toBeNull();
  expect(within(packageLine!).getByText(/₹4,16,850\.00/)).toBeTruthy();
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0] === '/api/v1/customer/cart/items' && call[1] === 'POST')).toBe(false);
});

it('uses the existing reserved checkout flow for solar package Buy Now', async () => {
  const pkg = {
    id: 961002, sku: 'SOL-HOME-5KW-OFF', name: 'Home 5 kW Off-Grid System', brand: 'Solar Works',
    systemType: 'OFF_GRID', batteryIncluded: true, warrantySummary: 'Manufacturer warranties apply.',
    technicalSpecifications: 'Battery-backed 5kW off-grid system.', description: null,
    systemCapacityKw: 5, packagePrice: 325000, taxRate: 5, published: true, inStock: true, version: 4,
    image: null, items: [{ productId: 951002, sku: 'BAT-1', name: 'Battery bank', quantity: 1, componentRole: 'BATTERY', unitPrice: 85000, taxRate: 5 }]
  };
  const packageCart = { id: 'cart-offgrid', vendorSlug: 'vendor-1', vendorName: 'Vendor A', items: [],
    packages: [{ packageId: pkg.id, sku: pkg.sku, name: pkg.name, brand: pkg.brand, systemType: pkg.systemType,
      batteryIncluded: true, quantity: 1, unitPrice: 325000, taxRate: 5, tax: 16250, total: 341250,
      available: true, packageVersion: 4, warrantySummary: pkg.warrantySummary,
      technicalSpecifications: pkg.technicalSpecifications, description: null, priceChanged: false, components: [] }],
    total: 341250, checkoutAvailable: false, message: 'Preview does not reserve stock.' };
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async (path, method) => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages') return [pkg];
    if (path === '/api/v1/customer/cart/packages' && method === 'POST') return packageCart;
    if (path === '/api/v1/customer/checkout/drafts') return [];
    return publicResult(path);
  });
  render(<Marketplace />);
  await screen.findByRole('heading', { name: pkg.name });
  fireEvent.click(screen.getByRole('button', { name: 'Buy Now' }));
  expect(await screen.findByRole('heading', { name: 'Checkout', level: 1 })).toBeTruthy();
  expect(window.location.pathname).toBe('/customer/reserved-cart');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/packages', 'POST', { packageId: 961002, quantity: 1 });
});



it('keeps other solar package purchase actions enabled while one package add is pending', async () => {
  const first = { id: 961101, sku: 'SOL-ON-3', name: 'On-Grid starter package', brand: 'Solar Works',
    systemType: 'ON_GRID', batteryIncluded: false, warrantySummary: 'Warranty A', technicalSpecifications: '3kW On-Grid',
    description: null, systemCapacityKw: 3, packagePrice: 125000, taxRate: 5, inStock: true, version: 1, items: [] };
  const second = { id: 961102, sku: 'SOL-OFF-5', name: 'Off-Grid home package', brand: 'Solar Works',
    systemType: 'OFF_GRID', batteryIncluded: true, warrantySummary: 'Warranty B', technicalSpecifications: '5kW Off-Grid',
    description: null, systemCapacityKw: 5, packagePrice: 225000, taxRate: 5, inStock: true, version: 1, items: [] };
  let releaseFirst!: (value: unknown) => void;
  const firstWrite = new Promise(resolve => { releaseFirst = resolve; });
  const nextCart = { ...cart, packages: [{ packageId: first.id, sku: first.sku, name: first.name, brand: first.brand,
    systemType: first.systemType, batteryIncluded: false, quantity: 1, unitPrice: first.packagePrice, taxRate: 5,
    tax: 6250, total: 131250, available: true, packageVersion: 1, priceChanged: false }], total: 131250 };
  vi.mocked(marketplaceApi).mockImplementation(async (path, method, body) => {
    if (path === '/api/v1/marketplace/vendors/vendor-1/packages') return [first, second];
    if (path === '/api/v1/customer/cart/packages' && method === 'POST' && (body as {packageId:number}).packageId === first.id) return firstWrite;
    if (path === '/api/v1/customer/cart/packages' && method === 'POST') return nextCart;
    return publicResult(path);
  });
  window.history.replaceState({}, '', '/vendors/vendor-1/solar-packages');
  render(<Marketplace />);
  await screen.findByRole('heading', { name: first.name });
  const firstCard = screen.getByRole('heading', { name: first.name }).closest('li')!;
  const secondCard = screen.getByRole('heading', { name: second.name }).closest('li')!;
  const firstAdd = within(firstCard).getByRole('button', { name: 'Add to Cart' });
  const secondAdd = within(secondCard).getByRole('button', { name: 'Add to Cart' });
  fireEvent.click(firstAdd);
  await waitFor(() => expect((firstAdd as HTMLButtonElement).disabled).toBe(true));
  expect((secondAdd as HTMLButtonElement).disabled).toBe(false);
  releaseFirst(nextCart);
  await waitFor(() => expect((firstAdd as HTMLButtonElement).disabled).toBe(false));
});
