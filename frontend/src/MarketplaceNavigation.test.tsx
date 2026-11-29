import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import MarketplaceNavigation from './MarketplaceNavigation';
import { navigationItems } from './navigation';

afterEach(() => {
  cleanup();
  window.history.replaceState({}, '', '/');
});

it('shows a single public shop entry without vendor discovery or selection', () => {
  render(<MarketplaceNavigation route="storefront-products" accountItems={[]} storefrontSlug="solar-selected" storefrontAvailable />);
  expect(screen.getByRole('link', { name: 'Shop' }).getAttribute('href')).toBe('/vendors/solar-selected/products');
  expect(screen.queryByRole('link', { name: 'Vendors' })).toBeNull();
  expect(screen.queryByRole('link', { name: 'Find a vendor for a quote' })).toBeNull();
  expect(screen.queryByText('My Account')).toBeNull();
  expect(screen.queryByRole('link', { name: 'Cart' })).toBeNull();
});

it('shows customer shortcuts and restores menu focus on Escape', () => {
  window.history.replaceState({}, '', '/vendors/sun');
  const accountItems = navigationItems('online').filter(item => ['customer-purchases', 'customer-cart'].includes(item.id));
  const onCategory = vi.fn();
  render(<MarketplaceNavigation route="customer-purchases" accountItems={accountItems} cartCount={3}
    categories={[{ id: '11', name: 'Solar pumps', count: 4 }]} onCategory={onCategory} />);
  expect(screen.getByRole('link', { name: /^Cart/ }).textContent).toMatch(/3/);
  const menu = screen.getByText('☰ Menu');
  menu.closest('details')!.open = true;
  const navigation = within(screen.getByRole('navigation', { name: 'Main navigation' }));
  expect(navigation.getByRole('link', { name: 'Your Purchases' }).getAttribute('aria-current')).toBe('page');
  fireEvent.click(navigation.getByRole('button', { name: 'Solar pumps' }));
  expect(onCategory).toHaveBeenCalledWith('11');
  menu.closest('details')!.open = true;
  fireEvent.keyDown(menu, { key: 'Escape' });
  expect(menu.closest('details')!.open).toBe(false);
  expect(document.activeElement).toBe(menu);
});
