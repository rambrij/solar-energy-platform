import { useEffect } from 'react';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';
import { followWorkspaceLink, marketplaceInfoPages } from './navigation';

export default function MarketplaceInfoPage({ page, seller, sellerLoading }: {
  page: typeof marketplaceInfoPages[number];
  sellerLoading: boolean;
  seller?: { slug: string; name: string };
}) {
  const contact = page.route === 'contact';
  useEffect(() => {
    const previous = document.title;
    document.title = page.label + ' | Saumya Solar';
    return () => { document.title = previous; };
  }, [page.label]);

  return <article className="solar-guide">
    <header className="solar-guide-hero">
      <h1>{page.label}</h1>
      <p>{contact
        ? 'Ask about products, request a quotation, or arrange a site survey.'
        : 'Saumya Solar brings solar products, packages, and practical buying guides together in one online store.'}</p>
    </header>
    {contact ? <div className="solar-guide-checklist marketplace-contact">
      {seller
        ? <><h2>Send a message to {seller.name}</h2><MarketplaceEnquiryForm key={seller.slug} slug={seller.slug} initialSubject="General Enquiry"/></>
        : sellerLoading ? <p role="status">Loading contact details…</p>
        : <p>Online enquiries are available when an online seller is configured. Please try again later.</p>}
    </div> : <>
      <section className="solar-guide-checklist">
        <h2>Plan your solar purchase</h2>
        <p>Browse the selected online seller’s products and published packages. Use the Solar Technology and Mounting Guide pages to compare options before requesting a quotation or site survey.</p>
      </section>
      <div className="solar-guide-actions">
        <a href="/shop" onClick={followWorkspaceLink}>Browse products</a>
        <a href="/shop/solar-packages" onClick={followWorkspaceLink}>Browse solar packages</a>
        <a href="/contact" onClick={followWorkspaceLink}>Contact us</a>
      </div>
    </>}
  </article>;
}
