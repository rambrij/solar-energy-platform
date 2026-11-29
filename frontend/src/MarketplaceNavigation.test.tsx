import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import MarketplaceNavigation from './MarketplaceNavigation';

afterEach(cleanup);

it('links straight to the catalogue and the separate public packages page', () => {
  render(<MarketplaceNavigation route="storefront-products" canViewCart={false} storefrontSlug="solar-selected" storefrontAvailable />);
  screen.getByText('☰ Menu').closest('details')!.open = true;
  const navigation = within(screen.getByRole('navigation', { name: 'Main navigation' }));
  const products = navigation.getByRole('link', { name: 'Products' });
  expect(products.getAttribute('href')).toBe('/vendors/solar-selected/products');
  expect(products.getAttribute('aria-current')).toBe('page');
  expect(navigation.getByRole('link', { name: 'Solar Packages' }).getAttribute('href')).toBe('/shop/solar-packages');
  expect(navigation.queryByRole('button', { name: 'Products' })).toBeNull();
  expect(screen.queryByRole('link', { name: 'Cart' })).toBeNull();
});

it('keeps customer cart access in the header and restores mobile menu focus on Escape', () => {
  render(<MarketplaceNavigation route="storefront-packages" canViewCart cartCount={3} />);
  expect(screen.getByRole('link', { name: /^Cart/ }).textContent).toMatch(/3/);
  expect(screen.queryByText('My Account')).toBeNull();
  const menu = screen.getByText('☰ Menu');
  menu.closest('details')!.open = true;
  expect(screen.getByRole('link', { name: 'Solar Packages' }).getAttribute('aria-current')).toBe('page');
  fireEvent.keyDown(menu, { key: 'Escape' });
  expect(menu.closest('details')!.open).toBe(false);
  expect(document.activeElement).toBe(menu);
});
