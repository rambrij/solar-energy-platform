import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import type { SolarPackage } from './MarketplaceVendorActions';
import { useLocationSearch } from './RouteOutlet';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';
import { followWorkspaceLink, marketplaceInfoPages, marketplaceQuotePage, solarPackagesPath } from './navigation';

export default function MarketplaceInfoPage({ page, seller, sellerLoading }: {
  page: typeof marketplaceInfoPages[number];
  sellerLoading: boolean;
  seller?: { slug: string; name: string };
}) {
  const enquiry = page.route === marketplaceQuotePage.route;
  const query=new URLSearchParams(useLocationSearch());
  const packageReference=query.get('packageId');
  const legacySku=query.get('packageSku')?.trim().slice(0,80);
  const packageId=packageReference&&/^[1-9][0-9]*$/.test(packageReference)&&Number.isSafeInteger(Number(packageReference))
    ?Number(packageReference):undefined;
  const lookupKey=packageReference!==null?'id:'+packageReference:legacySku?'sku:'+legacySku:undefined;
  const slug=seller?.slug;
  const [packageContext,setPackageContext]=useState<{slug:string;key:string;item?:SolarPackage}>();
  useEffect(()=>{
    if(!enquiry||!lookupKey||!slug||(packageReference!==null&&!packageId))return;
    let active=true;
    const lookup=packageId
      ?marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages/${packageId}`)
      :marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages`)
        .then((items:SolarPackage[])=>items.find(item=>item.sku===legacySku));
    lookup.then(item=>{if(active)setPackageContext({slug,key:lookupKey,item});})
      .catch(()=>{if(active)setPackageContext({slug,key:lookupKey});});
    return ()=>{active=false;};
  },[enquiry,packageId,legacySku,lookupKey,packageReference,slug]);
  const currentPackage=packageContext?.slug===slug&&packageContext?.key===lookupKey?packageContext:undefined;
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
        ? lookupKey&&!currentPackage?.item
          ? currentPackage||(packageReference!==null&&!packageId)?<p role="alert">This package is unavailable. <a href={marketplaceQuotePage.path}>Send a general request instead</a>.</p>:<p role="status">Loading package details…</p>
          : <MarketplaceEnquiryForm key={seller.slug+":"+(lookupKey??"")} slug={seller.slug} vendorName={seller.name}
              item={currentPackage?.item&&{kind:'package',id:currentPackage.item.id,name:currentPackage.item.name,
                sku:currentPackage.item.sku,overview:currentPackage.item.description??`${currentPackage.item.systemCapacityKw} kW solar system`}}/>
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
