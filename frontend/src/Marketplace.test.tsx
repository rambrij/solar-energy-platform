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
it('browses only the platform-selected public storefront without a customer account', async () => {
  sessionContext.customer = false;
  vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path));
  render(<Marketplace />); await screen.findByText('Solar Panel');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/storefront');
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].startsWith('/api/v1/marketplace/directory'))).toBe(false);
  expect(screen.queryByRole('link',{name:'Vendors'})).toBeNull();
  visitMarketplace('/shop');
  await waitFor(()=>expect(window.location.pathname).toBe('/vendors/vendor-1/products'));
  expect(screen.getByRole('heading',{name:'Vendor A storefront'})).toBeTruthy();
});
it('combines the vendor brand and category filters in the public catalogue request', async () => {
  const catalogue = [{ ...products[0], categoryId: 1, categoryName: 'Panels' }];
  vi.mocked(marketplaceApi).mockImplementation(async path => ({ ...publicResult(path, catalogue), brands: ['Solar Works'] }));
  render(<Marketplace />);
  await screen.findByRole('option', { name: 'Solar Works' });
  screen.getByText('Shop by category', { selector: 'summary' }).closest('details')!.open = true;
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
  window.history.replaceState({}, '', '/shop/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/packages') ? [] : publicResult(path));
  render(<Marketplace />);
  expect(await screen.findByText('This vendor has no published solar packages.')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Solar packages', level: 1 })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.includes('/catalogue') || path.startsWith('/api/v1/customer/'))).toBe(false);
});

it('opens vendor packages and opens the vendor enquiry with prefilled customer details', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path.endsWith('/packages')) return [{ id: 1, sku: 'SOL-HOME-BUNDLE-3KW-ON', name: 'Home bundle', systemCapacityKw: 3, packagePrice: 125000 }];
    if (path.endsWith('/profile')) return { displayName: 'Asha' };
    if (path === '/api/v1/customer/cart') return cart;
    return publicResult(path);
  });
  render(<Marketplace />);
  expect((await screen.findByRole('link', { name: 'Request a quote or survey' })).getAttribute('href')).toBe('/request-quote');
  fireEvent.click(screen.getByRole('link', { name: 'Solar Packages' }));
  await screen.findByRole('heading', { name: 'Home bundle' });
  expect(window.location.pathname).toBe('/shop/solar-packages');
  expect(screen.queryByText('Solar Panel')).toBeNull();
  expect(screen.getByText('Package price: ₹1,25,000.00')).toBeTruthy();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  fireEvent.click(screen.getByRole('link', { name: 'Ask this vendor about Home bundle' }));
  expect(window.location.pathname).toBe('/request-quote');
  expect(await screen.findByRole('heading', { level: 1, name: 'Request a quote or survey' })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(screen.queryByRole('region', { name: 'Solar packages' })).toBeNull();
  await waitFor(() => expect((screen.getByLabelText('Your name') as HTMLInputElement).value).toBe('Asha'));
  expect((screen.getByLabelText('Email address') as HTMLInputElement).value).toBe('customer@test.local');
  fireEvent.change(screen.getByLabelText('What do you need?'), { target: { value: 'Request a Site Survey' } });
  fireEvent.change(screen.getByLabelText('Your question'), { target: { value: 'Please call tomorrow.' } });
  fireEvent.click(screen.getByLabelText(/I agree to share/));
  fireEvent.click(screen.getByRole('button', { name: 'Send enquiry' }));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/enquiries', 'POST',
    expect.objectContaining({ message: 'Package SKU: SOL-HOME-BUNDLE-3KW-ON\n\nRequest a Site Survey\n\nPlease call tomorrow.', consent: true, linkToAccount: false })));
});

it('uses server cart totals and blocks payment completion at the provider gate', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => path.startsWith('/api/v1/customer/') ? cart : publicResult(path));
  render(<Marketplace />); fireEvent.click(await screen.findByText('Add or update Solar Panel in cart'));
  visitMarketplace('/customer/cart');await screen.findByText(/Current estimate: 110.00/);
  fireEvent.click(screen.getByText('Preview checkout'));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/quote', 'POST', {}));
  expect(screen.getAllByText(gate).length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: /^pay/i })).toBeNull();
});
it('keeps unrelated product buttons enabled while one cart write is pending and confirms success', async () => {
  const catalogue = [...products, { id: 2, sku: 'INV', name: 'Z Solar Inverter', price: 250, taxRate: 10, inStock: true }];
  let finishWrite!: (value: typeof cart) => void;
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/items') {
      return new Promise<typeof cart>(resolve => { finishWrite = resolve; });
    }
    return publicResult(path, catalogue);
  });
  render(<Marketplace />);
  const region = within(await screen.findByRole('region', { name: 'Vendor products' }));
  const cards = region.getAllByRole('listitem');
  const firstName = cards[0].querySelector('h3')?.textContent ?? 'Solar Panel';
  fireEvent.click(within(cards[0]).getByRole('button', { name: new RegExp(`^Add or update ${firstName} in cartimport { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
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
it('browses only the platform-selected public storefront without a customer account', async () => {
  sessionContext.customer = false;
  vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path));
  render(<Marketplace />); await screen.findByText('Solar Panel');
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/storefront');
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].startsWith('/api/v1/marketplace/directory'))).toBe(false);
  expect(screen.queryByRole('link',{name:'Vendors'})).toBeNull();
  visitMarketplace('/shop');
  await waitFor(()=>expect(window.location.pathname).toBe('/vendors/vendor-1/products'));
  expect(screen.getByRole('heading',{name:'Vendor A storefront'})).toBeTruthy();
});
it('combines the vendor brand and category filters in the public catalogue request', async () => {
  const catalogue = [{ ...products[0], categoryId: 1, categoryName: 'Panels' }];
  vi.mocked(marketplaceApi).mockImplementation(async path => ({ ...publicResult(path, catalogue), brands: ['Solar Works'] }));
  render(<Marketplace />);
  await screen.findByRole('option', { name: 'Solar Works' });
  screen.getByText('Shop by category', { selector: 'summary' }).closest('details')!.open = true;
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
  window.history.replaceState({}, '', '/shop/solar-packages');
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/packages') ? [] : publicResult(path));
  render(<Marketplace />);
  expect(await screen.findByText('This vendor has no published solar packages.')).toBeTruthy();
  expect(screen.getByRole('heading', { name: 'Solar packages', level: 1 })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  expect(vi.mocked(marketplaceApi).mock.calls.some(([path]) => path.includes('/catalogue') || path.startsWith('/api/v1/customer/'))).toBe(false);
});

it('opens vendor packages and opens the vendor enquiry with prefilled customer details', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path.endsWith('/packages')) return [{ id: 1, sku: 'SOL-HOME-BUNDLE-3KW-ON', name: 'Home bundle', systemCapacityKw: 3, packagePrice: 125000 }];
    if (path.endsWith('/profile')) return { displayName: 'Asha' };
    if (path === '/api/v1/customer/cart') return cart;
    return publicResult(path);
  });
  render(<Marketplace />);
  expect((await screen.findByRole('link', { name: 'Request a quote or survey' })).getAttribute('href')).toBe('/request-quote');
  fireEvent.click(screen.getByRole('link', { name: 'Solar Packages' }));
  await screen.findByRole('heading', { name: 'Home bundle' });
  expect(window.location.pathname).toBe('/shop/solar-packages');
  expect(screen.queryByText('Solar Panel')).toBeNull();
  expect(screen.getByText('Package price: ₹1,25,000.00')).toBeTruthy();
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/packages');
  fireEvent.click(screen.getByRole('link', { name: 'Ask this vendor about Home bundle' }));
  expect(window.location.pathname).toBe('/request-quote');
  expect(await screen.findByRole('heading', { level: 1, name: 'Request a quote or survey' })).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Vendor products' })).toBeNull();
  expect(screen.queryByRole('region', { name: 'Solar packages' })).toBeNull();
  await waitFor(() => expect((screen.getByLabelText('Your name') as HTMLInputElement).value).toBe('Asha'));
  expect((screen.getByLabelText('Email address') as HTMLInputElement).value).toBe('customer@test.local');
  fireEvent.change(screen.getByLabelText('What do you need?'), { target: { value: 'Request a Site Survey' } });
  fireEvent.change(screen.getByLabelText('Your question'), { target: { value: 'Please call tomorrow.' } });
  fireEvent.click(screen.getByLabelText(/I agree to share/));
  fireEvent.click(screen.getByRole('button', { name: 'Send enquiry' }));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-1/enquiries', 'POST',
    expect.objectContaining({ message: 'Package SKU: SOL-HOME-BUNDLE-3KW-ON\n\nRequest a Site Survey\n\nPlease call tomorrow.', consent: true, linkToAccount: false })));
});

it('uses server cart totals and blocks payment completion at the provider gate', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => path.startsWith('/api/v1/customer/') ? cart : publicResult(path));
  render(<Marketplace />); fireEvent.click(await screen.findByText('Add or update Solar Panel in cart'));
  visitMarketplace('/customer/cart');await screen.findByText(/Current estimate: 110.00/);
  fireEvent.click(screen.getByText('Preview checkout'));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/quote', 'POST', {}));
  expect(screen.getAllByText(gate).length).toBeGreaterThan(0);
  expect(screen.queryByRole('button', { name: /^pay/i })).toBeNull();
});
) }));
  await waitFor(() => expect(finishWrite).toBeTruthy());

  const firstCard = within(cards[0]);
  expect((firstCard.getByRole('button', { name: 'Adding to cart…' }) as HTMLButtonElement).disabled).toBe(true);
  const otherAddButton = within(cards[1]).getByRole('button', { name: /^Add or update .* in cart$/ });
  expect((otherAddButton as HTMLButtonElement).disabled).toBe(false);

  finishWrite(cart);
  await screen.findByText(`Cart updated: 1 × ${firstName}.`);
  expect((within(cards[0]).getByRole('button', { name: /^Add or update .* in cart$/ }) as HTMLButtonElement).disabled).toBe(false);
});
it('does not expose a customer cart-switch action when the public seller changes', async () => {
  const original = { ...cart, id: 'cart-b', vendorSlug: 'vendor-2', vendorName: 'Previous Seller' };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/items') throw new MarketplaceError(409);
    if (path === '/api/v1/customer/cart') return original;
    return publicResult(path);
  });
  render(<Marketplace />); fireEvent.click(await screen.findByText('Add or update Solar Panel in cart'));
  await screen.findByRole('alert');
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByText('Confirm vendor switch')).toBeNull();
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].endsWith('/switch'))).toBe(false);
});
it('explains customer authorization failures without clearing a cart', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => { if (path.startsWith('/api/v1/customer/')) throw new MarketplaceError(403); return publicResult(path); });
  window.history.replaceState({},'','/customer/cart');render(<Marketplace />); fireEvent.click(await screen.findByText('Sign in / reload my cart'));
  await screen.findByText(/Staff credentials are separate/);
  expect(screen.queryByRole('dialog')).toBeNull();
});
it('reports changed stock at preview rather than claiming an order was completed', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => { if (path.endsWith('/quote')) throw new MarketplaceError(409); return path.startsWith('/api/v1/customer/') ? cart : publicResult(path); });
  window.history.replaceState({},'','/customer/cart');render(<Marketplace />); fireEvent.click(await screen.findByText('Sign in / reload my cart')); await screen.findByText('Preview checkout');
  fireEvent.click(screen.getByText('Preview checkout')); await screen.findByText(/A cart item is unavailable/);
  expect(screen.getByText(/Current estimate: 110.00/)).toBeTruthy();
});
it('loads own archived carts and requires confirmation before restoring', async () => {
  const archived = { ...cart, id: 'saved-cart', vendorName: 'Saved Vendor' };
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === '/api/v1/customer/cart/history') return [archived];
    return path.startsWith('/api/v1/customer/') ? cart : publicResult(path);
  });
  window.history.replaceState({},'','/customer/saved-carts');render(<Marketplace />); fireEvent.click(await screen.findByText('Load archived carts'));
  fireEvent.click(await screen.findByText('Restore Saved Vendor cart'));
  await screen.findByRole('dialog');
  expect(vi.mocked(marketplaceApi).mock.calls.some(call => call[0].endsWith('/restore'))).toBe(false);
  fireEvent.click(screen.getByText('Keep active cart')); expect(screen.queryByRole('dialog')).toBeNull();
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
  visitMarketplace('/customer/cart');await screen.findByText(/Current estimate: 110.00/);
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
  fireEvent.change(within(dialog).getByLabelText('Product detail quantity'), { target: { value: '2' } }); fireEvent.click(within(dialog).getByText('Add or update this product in cart'));
  await waitFor(() => expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items', 'POST', { productId: 1, quantity: 2 }));
  expect(screen.queryByRole('dialog')).toBeNull(); expect(window.location.search).toBe('');
});

it('navigates tenant catalogue categories and shows approved offers without modifying the cart', async () => {
 const catalogue = [{ ...products[0], categoryId: 1, categoryName: 'Panels', price: 90, listPrice: 100, discountPercent: 10 }, { id: 2, sku: 'INV', name: 'Inverter', price: 200, taxRate: 0, inStock: true, categoryId: 2, categoryName: 'Inverters' }];
 vi.mocked(marketplaceApi).mockImplementation(async path => publicResult(path,catalogue));
 render(<Marketplace/>); await screen.findByText('Solar Panel'); screen.getByText('Shop by category', { selector: 'summary' }).closest('details')!.open = true; const navigation = within(screen.getByRole('navigation', { name: 'Product categories' }));
 expect(screen.getByText('10% approved offer')).toBeTruthy(); fireEvent.click(navigation.getByRole('button', { name: /Inverters/ }));
 expect(screen.queryByText('Solar Panel')).toBeNull(); expect(await screen.findByText('Inverter')).toBeTruthy();
 fireEvent.click(screen.getByRole('button', { name: 'Clear filters' })); await screen.findByText('Solar Panel');
 expect(vi.mocked(marketplaceApi).mock.calls.every(call => call[0].startsWith('/api/v1/marketplace/') || (['/api/v1/customer/cart', '/api/v1/customer/profile'].includes(call[0]) && call[1] === undefined))).toBe(true);
});

it('edits a cart using its owning vendor rather than the currently browsed storefront',async()=>{
 window.history.replaceState({},'','/customer/cart');vi.mocked(marketplaceApi).mockImplementation(async(path,_method,body)=>path==='/api/v1/customer/cart'?cart:path==='/api/v1/customer/cart/items'?{...cart,items:[{...cart.items[0],quantity:(body as {quantity:number}).quantity}],total:220}:publicResult(path));render(<Marketplace/>);fireEvent.click(await screen.findByText('Sign in / reload my cart'));fireEvent.click(await screen.findByLabelText('Increase cart Solar Panel'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:2}));expect(screen.queryByRole('dialog')).toBeNull();
});
it('retries an unknown cart increment as the same absolute quantity',async()=>{
 let attempts=0;vi.mocked(marketplaceApi).mockImplementation(async path=>{if(path==='/api/v1/customer/cart')return cart;if(path==='/api/v1/customer/cart/items'){if(++attempts===1)throw new Error('Lost response');return {...cart,items:[{...cart.items[0],quantity:2}],total:220};}return publicResult(path);});window.history.replaceState({},'','/customer/cart');render(<Marketplace/>);fireEvent.click(await screen.findByText('Sign in / reload my cart'));fireEvent.click(await screen.findByLabelText('Increase cart Solar Panel'));await screen.findByRole('alert');fireEvent.click(screen.getByLabelText('Increase cart Solar Panel'));await waitFor(()=>expect(attempts).toBe(2));const commands=vi.mocked(marketplaceApi).mock.calls.filter(call=>call[0]==='/api/v1/customer/cart/items');expect(commands[0][2]).toEqual(commands[1][2]);
});
it('allows reducing an unavailable stock quantity and validates direct quantity edits',async()=>{
 const unavailable={...cart,items:[{...cart.items[0],quantity:3,available:false}]};vi.mocked(marketplaceApi).mockImplementation(async path=>path==='/api/v1/customer/cart'?unavailable:path==='/api/v1/customer/cart/items'?cart:publicResult(path));window.history.replaceState({},'','/customer/cart');render(<Marketplace/>);fireEvent.click(await screen.findByText('Sign in / reload my cart'));fireEvent.click(await screen.findByLabelText('Decrease cart Solar Panel'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:2}));fireEvent.change(screen.getByLabelText('Cart quantity for Solar Panel'),{target:{value:'0'}});expect((screen.getByText('Update cart Solar Panel') as HTMLButtonElement).disabled).toBe(true);fireEvent.change(screen.getByLabelText('Cart quantity for Solar Panel'),{target:{value:'5'}});fireEvent.click(screen.getByLabelText('Increase cart Solar Panel'));await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/cart/items','POST',{productId:1,quantity:6}));
});

it('shows server checkout review and invalidates it when quantities are edited',async()=>{
 vi.mocked(marketplaceApi).mockImplementation(async path=>path.startsWith('/api/v1/customer/')?cart:publicResult(path));render(<Marketplace/>);fireEvent.click(await screen.findByText('Add or update Solar Panel in cart'));visitMarketplace('/customer/cart');await screen.findByText(/Current estimate/);fireEvent.click(screen.getByText('Preview checkout'));
 const review=await screen.findByRole('region',{name:'Checkout review'});expect(within(review).getByText(/Seller: Vendor A/)).toBeTruthy();expect(within(review).getByText(/No payment has been taken/)).toBeTruthy();fireEvent.change(screen.getByLabelText('Cart quantity for Solar Panel'),{target:{value:'2'}});expect(screen.queryByRole('region',{name:'Checkout review'})).toBeNull();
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
 vi.mocked(marketplaceApi).mockImplementation(async path=>{if(path==='/api/v1/customer/cart/items')return cart;if(path.includes('/catalogue?')&&failed)throw new Error('Offline');return publicResult(path);});render(<Marketplace/>);fireEvent.click(await screen.findByText('Add or update Solar Panel in cart'));visitMarketplace('/customer/cart');await screen.findByText(/Current estimate: 110.00/);visitMarketplace('/vendors/vendor-1/products');await screen.findByText('Solar Panel');failed=true;fireEvent.change(screen.getByLabelText('Sort products'),{target:{value:'price-low'}});await screen.findByText('Retry catalogue');expect(screen.queryByText(/Current estimate: 110.00/)).toBeNull();expect(screen.queryByText('Add or update Solar Panel in cart')).toBeNull();failed=false;fireEvent.click(screen.getByText('Retry catalogue'));await screen.findByText('Add or update Solar Panel in cart');visitMarketplace('/customer/cart');await screen.findByText(/Current estimate: 110.00/);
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
  fireEvent.click(screen.getByText('Add or update Solar Panel in cart'));visitMarketplace('/customer/cart');
  const current = () => screen.getByRole('list', { name: 'Shopping steps' }).querySelector('[aria-current="step"]')?.textContent ?? '';
  await waitFor(() => expect(current()).toContain('Review one vendor cart'));
});

it('navigates from the sidebar cart and back via the logo without remounting the storefront session', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => path === '/api/v1/customer/cart' ? cart : publicResult(path));
  render(<Marketplace />);
  await screen.findByText('Solar Panel');
  const header = within(screen.getByRole('banner'));
  expect(header.queryByRole('link', { name: /^Cart/ })).toBeNull();
  expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/cart');
  const sidebar = within(screen.getByRole('navigation', { name: 'Workspace sections' }));
  expect(fireEvent.click(sidebar.getByRole('link', { name: 'My Single-Vendor Cart' }))).toBe(false);
  expect(await screen.findByRole('region', { name: 'Customer cart' })).toBeTruthy();
  expect(fireEvent.click(screen.getByRole('link', { name: 'Saumya Solar home' }))).toBe(false);
  expect(await screen.findByText('Solar Panel')).toBeTruthy();
  expect(vi.mocked(marketplaceApi).mock.calls.filter(([path]) => path === '/api/v1/marketplace/storefront')).toHaveLength(1);
});

it('opens the catalogue from packages and keeps search available on the page', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/shop/solar-packages');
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


it('renders package brand, topology, component details, warranty and the repository-backed panel image', async () => {
  sessionContext.customer = false;
  window.history.replaceState({}, '', '/shop/solar-packages');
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
  vi.mocked(marketplaceApi).mockImplementation(async path => path.endsWith('/packages') ? [pkg] : publicResult(path));
  render(<Marketplace />);
  expect(await screen.findByRole('heading', { name: pkg.name })).toBeTruthy();
  expect(screen.getByText('Tata Power Solar · On-Grid')).toBeTruthy();
  expect(screen.getByText('3 kW system · No battery')).toBeTruthy();
  expect(screen.getByRole('img', { name: 'Representative N-type rooftop PV module' }).getAttribute('src')).toBe(pkg.image.url);
  const summary = screen.getByText('Package components and specifications');
  fireEvent.click(summary);
  expect(await screen.findByText(/PV array 6 x 550Wp = 3.3kWp/)).toBeTruthy();
  expect(screen.getByText(pkg.warrantySummary)).toBeTruthy();
  expect(screen.getByText(/Panel: Tata Power Solar 550Wp/)).toBeTruthy();
  expect(screen.getByRole('link', { name: /Ask this vendor about/ }).getAttribute('href'))
    .toContain('packageSku=SOL-TATA-3KW-ON');
});
