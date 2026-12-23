import { expect, it } from 'vitest';
import { availableNavigation, navigationItems, navigationPath, publicMarketplaceNavigation, resolveWorkspaceRoute, selectedNavigation, solarPackageDetailId } from './navigation';

it('groups unique workspace destinations without exposing unrelated modules', () => {
  for (const mode of ['pos', 'online'] as const) {
    const items = navigationItems(mode);
    expect(new Set(items.map(item => item.id)).size).toBe(items.length);
    expect(new Set(items.map(item => item.path)).size).toBe(items.length);
  }
  expect(navigationItems('online').some(item => item.id === 'cash-refunds')).toBe(false);
  expect(navigationItems('pos').some(item => item.id === 'vendor-customer-crm')).toBe(true);
  expect(navigationItems('pos').some(item => item.id === 'shipment-management')).toBe(true);
  expect(navigationItems('online').some(item => item.id === 'customer-service-visits')).toBe(true);
  expect(availableNavigation('pos', new Set(['checkout', 'order-history'])).map(item => item.id)).toEqual(['checkout', 'order-history']);
});

it('keeps catalogue discovery out of customer account navigation while retaining customer destinations', () => {
  const items = navigationItems('online');
  expect(items.some(item => item.id === 'storefront-products' || item.group === 'Catalogue')).toBe(false);
  expect(publicMarketplaceNavigation).toMatchObject({ id: 'storefront-products', path: '/shop', label: 'Solar Products' });
  expect(items.some(item => item.id === 'customer-quotations')).toBe(true);
  expect(items.some(item => item.id === 'customer-installations')).toBe(true);
  expect(items.some(item => item.id === 'customer-warranties')).toBe(true);
});

it('resolves current workspace paths only', () => {
  expect(resolveWorkspaceRoute('pos', '/vendor/pos')).toBe('checkout');
  expect(resolveWorkspaceRoute('pos', '/vendor/pos/products')).toBe('product-management');
  expect(resolveWorkspaceRoute('pos', '/vendor/customers')).toBe('vendor-customer-crm');
  expect(resolveWorkspaceRoute('pos', '/vendor/pos/suppliers')).toBe('supplier-management');
  expect(resolveWorkspaceRoute('pos', '/vendor/pos/purchase-orders')).toBe('purchase-order-management');
  expect(resolveWorkspaceRoute('pos', '/vendor/shipments')).toBe('shipment-management');
  expect(resolveWorkspaceRoute('pos', '/vendor')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/customer/cart')).toBe('customer-cart');
  expect(resolveWorkspaceRoute('online', '/customer/purchases')).toBe('customer-purchases');
  expect(resolveWorkspaceRoute('online', '/customer/dashboard')).toBe('customer-dashboard');
  expect(resolveWorkspaceRoute('online', '/customer/associate')).toBe('customer-purchases');
});

it('routes only the selected-storefront route shape and valid product detail IDs', () => {
  expect(resolveWorkspaceRoute('online', '/')).toBe('solar-home');
  expect(resolveWorkspaceRoute('online', '/shop')).toBe('storefront-products');
  expect(resolveWorkspaceRoute('online', '/shop/solar-packages')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/shop/solar-packages/961007')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/0')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/abc')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/01')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/961007/extra')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/shop/unknown')).toBe('not-found');
  expect(solarPackageDetailId('/shop/solar-packages/961007')).toBeUndefined();
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages')).toBe('storefront-packages');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/961007')).toBe('storefront-packages');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/solar-packages/9007199254740992')).toBe('not-found');
  expect(solarPackageDetailId('/vendors/solar-selected/solar-packages/961007')).toBe(961007);
  expect(solarPackageDetailId('/vendors/solar-selected/products/961007')).toBeUndefined();
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/products')).toBe('storefront-products');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/products/12')).toBe('storefront-products');
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/marketplace')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/marketplace/cartography')).toBe('not-found');
});

it('does not resolve malformed routes or old product/fragment aliases', () => {
  expect(resolveWorkspaceRoute('online', '/vendors/solar-selected/products/ABC')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/vendors/%ZZ/products')).toBe('not-found');
  expect(resolveWorkspaceRoute('online', '/marketplace/reserved-cart')).toBe('not-found');
  expect(resolveWorkspaceRoute('pos', '/vendor/pos/products-old')).toBe('not-found');
  expect(selectedNavigation(navigationItems('pos'), 'not-found')).toBeUndefined();
});

it('keeps navigation on the canonical selected storefront', () => {
  expect(navigationPath('online', 'storefront-products', '/vendors/vendor-1/products/12')).toBe('/vendors/vendor-1/products');
  expect(navigationPath('online', 'storefront-products', '/customer/cart')).toBe('/shop');
  expect(selectedNavigation(navigationItems('pos'), 'cash-refunds')?.label).toBe('Cash Refunds');
});
