import { useEffect } from 'react';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';
import { followWorkspaceLink, marketplaceInfoPages, marketplaceQuotePage, solarPackagesPath } from './navigation';

export default function MarketplaceInfoPage({ page, seller, sellerLoading }: {
  page: typeof marketplaceInfoPages[number];
  sellerLoading: boolean;
  seller?: { slug: string; name: string };
}) {
  const enquiry = page.route === marketplaceQuotePage.route;
  const packageSku = new URLSearchParams(window.location.search).get('packageSku')?.trim().slice(0,80) || undefined;
  useEffect(() => {
    const previous = document.title;
    document.title = page.label + ' | Saumya Solar';
    return () => { document.title = previous; };
  }, [page.label]);

  return <article className="solar-guide">
    <header className="solar-guide-hero">
      <h1>{page.label}</h1>
      <p>{enquiry
        ? 'Ask about products, request a quotation, or arrange a site survey.'
        : 'Saumya Solar helps you explore solar equipment and plan a system for your home or business.'}</p>
    </header>
    {enquiry ? <div className="solar-guide-checklist marketplace-enquiry">
      {seller
        ? <><h2>Send a message to {seller.name}</h2><MarketplaceEnquiryForm key={seller.slug+":"+ (packageSku??"")} slug={seller.slug} packageSku={packageSku}/></>
        : sellerLoading ? <p role="status">Loading enquiry form…</p>
        : <p>Online enquiries are available when an online seller is configured. Please try again later.</p>}
    </div> : <>
      <section className="solar-guide-checklist">
        <h2>Plan your solar purchase</h2>
        <p>Compare solar equipment and complete packages. Use the Solar Technology and Mounting Guide pages to narrow down your options before requesting a quote or site survey.</p>
      </section>
      <div className="solar-guide-actions">
        <a href="/shop" onClick={followWorkspaceLink}>Browse products</a>
        {seller && <a href={solarPackagesPath(seller.slug)} onClick={followWorkspaceLink}>Browse solar packages</a>}
        <a href={marketplaceQuotePage.path} onClick={followWorkspaceLink}>{marketplaceQuotePage.label}</a>
      </div>
    </>}
  </article>;
}
