import { useEffect, useId, useRef, useState, type MouseEvent } from 'react';
import type { CategoryChoice } from './CategoryNav';
import { followWorkspaceLink, marketplaceGuides, marketplaceInfoPages, marketplaceQuotePage } from './navigation';

type Props = {
  route: string;
  storefrontSlug?: string;
  categories?: CategoryChoice[];
  categoriesUnavailable?: boolean;
  onBrowseCategories?: () => void;
};

export default function MarketplaceNavigation({
  route, storefrontSlug, categories, categoriesUnavailable, onBrowseCategories,
}: Props) {
  const catalogue = storefrontSlug ? '/vendors/' + encodeURIComponent(storefrontSlug) + '/products' : '/shop';
  const menu = useRef<HTMLDetailsElement>(null);
  const categoryToggle = useRef<HTMLButtonElement>(null);
  const categoryPanel = useId();
  const [productsOpen, setProductsOpen] = useState(false);

  useEffect(() => {
    const desktop = window.matchMedia?.('(min-width: 1050px)');
    if (!desktop) return;
    const sync = () => {
      if (menu.current) menu.current.open = desktop.matches;
      setProductsOpen(false);
    };
    sync();
    desktop.addEventListener('change', sync);
    return () => desktop.removeEventListener('change', sync);
  }, []);

  function showProducts(open: boolean) {
    setProductsOpen(open);
    if (open) onBrowseCategories?.();
  }

  function openPage(event: MouseEvent<HTMLAnchorElement>) {
    if (!followWorkspaceLink(event)) return;
    setProductsOpen(false);
    if (menu.current && !window.matchMedia?.('(min-width: 1050px)').matches) menu.current.open = false;
  }

  return <div className="marketplace-header-links">
    <details ref={menu} className="marketplace-menu" onKeyDown={event => {
      if (event.key !== 'Escape' || !menu.current?.open) return;
      if (productsOpen) {
        event.stopPropagation();
        setProductsOpen(false);
        categoryToggle.current?.focus();
      } else if (!window.matchMedia?.('(min-width: 1050px)').matches) {
        menu.current.open = false;
        menu.current.querySelector('summary')?.focus();
      }
    }}>
      <summary>☰ Menu</summary>
      <nav aria-label="Main navigation">
        <div className="marketplace-products-menu"
          onPointerEnter={event => {
            if (event.pointerType === 'mouse' && window.matchMedia?.('(min-width: 1050px)').matches) showProducts(true);
          }}
          onPointerLeave={event => {
            if (event.pointerType === 'mouse' && window.matchMedia?.('(min-width: 1050px)').matches
              && !event.currentTarget.contains(document.activeElement)) setProductsOpen(false);
          }}
          onBlur={event => {
            if (!event.currentTarget.contains(event.relatedTarget)) setProductsOpen(false);
          }}>
          <a href={catalogue} aria-current={route === 'storefront-products' ? 'page' : undefined} onClick={openPage}>Products</a>
          <button ref={categoryToggle} type="button" className="marketplace-products-toggle" aria-label="Product categories"
            aria-expanded={productsOpen} aria-controls={categoryPanel} onClick={() => showProducts(!productsOpen)}>
            <span aria-hidden="true">⌄</span>
          </button>
          <div id={categoryPanel} className="marketplace-products-panel" inert={!productsOpen}>
            <div className="marketplace-products-panel-content">
              <a href={catalogue} onClick={openPage}>All products</a>
              {categories?.map(category => <a key={category.id} onClick={openPage}
                href={catalogue + '?' + new URLSearchParams({ category: category.id })}>{category.name}</a>)}
              {!categories && storefrontSlug && <span role="status">{categoriesUnavailable ? 'Categories unavailable. Open all products to browse.' : 'Loading categories…'}</span>}
            </div>
          </div>
        </div>
        <a href="/shop/solar-packages" aria-current={route === 'storefront-packages' ? 'page' : undefined} onClick={openPage}>Solar Packages</a>
        {marketplaceGuides.map(guide => <a key={guide.route} href={guide.path}
          aria-current={route === guide.route ? 'page' : undefined} onClick={openPage}>{guide.label}</a>)}
        <div className="marketplace-info-links">
          {marketplaceInfoPages.map(page => <a key={page.route} href={page.path} onClick={openPage}
            className={page === marketplaceQuotePage ? 'marketplace-enquiry-link' : undefined}
            aria-current={route === page.route ? 'page' : undefined}>{page.label}</a>)}
        </div>
      </nav>
    </details>
  </div>;
}
