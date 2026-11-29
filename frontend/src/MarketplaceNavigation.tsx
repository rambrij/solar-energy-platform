import { useEffect, useRef } from 'react';
import type { CategoryChoice } from './CategoryNav';
import { navigationPath, type NavigationItem } from './navigation';

type Props = {
  accountItems: NavigationItem[];
  route: string;
  categories?: CategoryChoice[];
  onCategory?: (id: string) => void;
  cartCount?: number;
  storefrontAvailable?: boolean;
  storefrontSlug?: string;
};

export default function MarketplaceNavigation({ accountItems, route, categories, onCategory, cartCount, storefrontAvailable = false, storefrontSlug }: Props) {
  const catalogue = storefrontAvailable && storefrontSlug ? '/vendors/' + encodeURIComponent(storefrontSlug) + '/products' : '/shop';
  const menu = useRef<HTMLDetailsElement>(null);
  useEffect(() => {
    const desktop = window.matchMedia?.('(min-width: 1050px)');
    if (!desktop) return;
    const sync = () => { if (menu.current) menu.current.open = desktop.matches; };
    sync();
    desktop.addEventListener('change', sync);
    return () => desktop.removeEventListener('change', sync);
  }, []);
  const closeMenu = () => {
    if (!menu.current) return;
    if (!window.matchMedia?.('(min-width: 1050px)').matches) menu.current.open = false;
    menu.current.querySelectorAll('details[open]').forEach(item => item.removeAttribute('open'));
  };
  return <div className="marketplace-header-links">
    <details ref={menu} className="marketplace-menu" onKeyDown={event => {
      if (event.key !== 'Escape' || !menu.current?.open) return;
      const summary = (event.target as HTMLElement).closest('.marketplace-submenu')?.querySelector('summary');
      closeMenu();
      (summary ?? menu.current.querySelector('summary'))?.focus();
    }}>
      <summary>☰ Menu</summary>
      <nav aria-label="Main navigation">
        <a href={catalogue} onClick={closeMenu}>Shop</a>
        <details className="marketplace-submenu">
          <summary>Products</summary>
          <a href={catalogue} onClick={closeMenu}>Browse products</a>
          {categories?.map(category => <button key={category.id} type="button" onClick={() => {
            onCategory?.(category.id);
            closeMenu();
            document.getElementById('marketplace-product-search')?.focus();
          }}>{category.name}</button>)}
        </details>
        <a href={catalogue + '#solar-packages'} onClick={closeMenu}>Solar Packages</a>
        <a href={catalogue + '#marketplace-product-search'} onClick={closeMenu}>Search products</a>
        {accountItems.length > 0 && <details className="marketplace-submenu">
          <summary>My Account</summary>
          {accountItems.map(item => <a key={item.id} href={navigationPath('online', item.id)} aria-current={item.id === route ? 'page' : undefined} onClick={closeMenu}>{item.label}</a>)}
        </details>}
      </nav>
    </details>
    {accountItems.some(item => item.id === 'customer-cart') && <a href={navigationPath('online', 'customer-cart')}>Cart{cartCount !== undefined && <span className="badge"> {cartCount}</span>}</a>}
    {storefrontAvailable && <a className="marketplace-enquiry-link" href={catalogue + '#vendor-enquiry'}>Request a quote or survey</a>}
  </div>;
}
