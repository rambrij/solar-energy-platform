import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import MarketplaceNavigation from './MarketplaceNavigation';

afterEach(() => { cleanup(); window.history.replaceState({}, '', '/'); });

it('links straight to the catalogue and the separate public packages page', () => {
  render(<MarketplaceNavigation route="storefront-products" storefrontSlug="solar-selected" />);
  screen.getByText('☰ Menu').closest('details')!.open = true;
  const navigation = within(screen.getByRole('navigation', { name: 'Main navigation' }));
  const products = navigation.getByRole('link', { name: 'Products' });
  expect(products.getAttribute('href')).toBe('/vendors/solar-selected/products');
  expect(products.getAttribute('aria-current')).toBe('page');
  expect(navigation.getByRole('link', { name: 'Solar Packages' }).getAttribute('href')).toBe('/vendors/solar-selected/solar-packages');
  expect(navigation.getByRole('link', { name: 'About' }).getAttribute('href')).toBe('/about');
  expect(navigation.queryByRole('link', { name: 'Solar Technology' })).toBeNull();
  expect(navigation.queryByRole('link', { name: 'Mounting Guide' })).toBeNull();
  expect(navigation.queryByRole('link', { name: 'Request a Quote / Survey' })).toBeNull();
  expect(navigation.getByRole('button', { name: 'Product categories' }).getAttribute('aria-expanded')).toBe('false');
  expect(screen.queryByRole('link', { name: 'Cart' })).toBeNull();
  expect(navigation.queryByRole('link', { name: 'Search products' })).toBeNull();
});

it('restores mobile menu focus on Escape', () => {
  render(<MarketplaceNavigation route="storefront-packages" storefrontSlug="solar-selected" />);
  expect(screen.queryByText('My Account')).toBeNull();
  const menu = screen.getByText('☰ Menu');
  menu.closest('details')!.open = true;
  expect(screen.getByRole('link', { name: 'Solar Packages' }).getAttribute('aria-current')).toBe('page');
  fireEvent.keyDown(menu, { key: 'Escape' });
  expect(menu.closest('details')!.open).toBe(false);
  expect(document.activeElement).toBe(menu);
});

it('opens the category panel from its disclosure and follows a category link without a document reload', () => {
  const onBrowseCategories = vi.fn();
  render(<MarketplaceNavigation route="storefront-packages" storefrontSlug="solar-selected"
    categories={[{ id: '7', name: 'Solar panels', count: 4 }]} onBrowseCategories={onBrowseCategories} />);
  screen.getByText('☰ Menu').closest('details')!.open = true;
  const toggle = screen.getByRole('button', { name: 'Product categories' });
  fireEvent.click(toggle);
  expect(onBrowseCategories).toHaveBeenCalledOnce();
  expect(toggle.getAttribute('aria-expanded')).toBe('true');
  fireEvent.keyDown(toggle, { key: 'Escape' });
  expect(toggle.getAttribute('aria-expanded')).toBe('false');
  expect(document.activeElement).toBe(toggle);
  fireEvent.click(toggle);
  const link = screen.getByRole('link', { name: 'Solar panels' });
  expect(fireEvent.click(link)).toBe(false);
  expect(window.location.pathname + window.location.search).toBe('/vendors/solar-selected/products?category=7');
});
