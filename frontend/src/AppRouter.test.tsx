import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import AppRouter from './AppRouter';
import { marketplaceApi } from './marketplaceApi';
import { navigateTo } from './navigation';
import { useSession, type ActorType } from './session';

vi.mock('./session', () => ({ useSession: vi.fn(), restoreSession: vi.fn() }));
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
  expect(await screen.findByRole('heading', { name: 'Solar Vendor' })).toBeTruthy();
  act(() => navigateTo('/shop'));
  await waitFor(()=>expect(window.location.pathname).toBe('/vendors/solar/products'));
  expect(screen.getByRole('heading', { name: 'Solar Vendor' })).toBeTruthy();
  act(() => navigateTo('/vendors/solar/products/12'));
  expect(await screen.findByRole('heading', { name: 'Public panel' })).toBeTruthy();
  expect(screen.queryByRole('button', { name: /add or update/i })).toBeNull();
  expect(screen.queryByText('Vendor POS surface')).toBeNull();
  act(() => navigateTo('/customer/cart'));
  expect(screen.getByRole('alert').textContent).toContain('Access denied');
  expect(marketplaceApi).not.toHaveBeenCalledWith('/api/v1/customer/cart');
});

it.each(['CUSTOMER', 'VENDOR', 'PLATFORM'] as const)('rechecks %s access when navigating across workspace URLs', actor => {
  authenticate(actor);
  vi.mocked(marketplaceApi).mockResolvedValue({ items: [] });
  window.history.replaceState({}, '', '/customer/cart');
  render(<AppRouter />);
  expect(Boolean(screen.queryByRole('heading', { name: 'My single-vendor cart', level: 2 }))).toBe(actor === 'CUSTOMER');
  act(() => navigateTo('/vendor/pos'));
  expect(Boolean(screen.queryByText('Vendor POS surface'))).toBe(actor === 'VENDOR');
  act(() => navigateTo('/platform'));
  expect(Boolean(screen.queryByText('Platform administration surface'))).toBe(actor === 'PLATFORM');
  expect(screen.queryByText('Vendor POS surface')).toBeNull();
});

it('routes the vendor workspace root to the POS workspace instead of Page not found', () => {
  authenticate('VENDOR');
  window.history.replaceState({}, '', '/vendor');
  render(<AppRouter />);
  expect(screen.getByText('Vendor POS surface')).toBeTruthy();
  expect(screen.queryByText('Page not found')).toBeNull();
});
