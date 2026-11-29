import { useEffect, useRef, type MouseEvent } from 'react';
import { navigateTo, navigationPath } from './navigation';

type Props = {
  canViewCart: boolean;
  route: string;
  cartCount?: number;
  storefrontAvailable?: boolean;
  storefrontSlug?: string;
};

export default function MarketplaceNavigation({ canViewCart, route, cartCount, storefrontAvailable = false, storefrontSlug }: Props) {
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
  };
  const openPage = (event: MouseEvent<HTMLAnchorElement>) => {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    closeMenu();
    navigateTo(event.currentTarget.pathname);
  };
  return <div className="marketplace-header-links">
    <details ref={menu} className="marketplace-menu" onKeyDown={event => {
      if (event.key !== 'Escape' || !menu.current?.open) return;
      closeMenu();
      menu.current.querySelector('summary')?.focus();
    }}>
      <summary>☰ Menu</summary>
      <nav aria-label="Main navigation">
        <a href={catalogue} aria-current={route==='storefront-products'?'page':undefined} onClick={openPage}>Products</a>
        <a href="/shop/solar-packages" aria-current={route==='storefront-packages'?'page':undefined} onClick={openPage}>Solar Packages</a>
        <a href={catalogue + '#marketplace-product-search'} onClick={closeMenu}>Search products</a>
      </nav>
    </details>
    {canViewCart && <a href={navigationPath('online', 'customer-cart')}>Cart{cartCount !== undefined && <span className="badge"> {cartCount}</span>}</a>}
    {storefrontAvailable && <a className="marketplace-enquiry-link" href={catalogue + '#vendor-enquiry'}>Request a quote or survey</a>}
  </div>;
}
