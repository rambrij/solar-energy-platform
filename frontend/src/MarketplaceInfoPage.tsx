import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import type { SolarPackage } from './MarketplaceVendorActions';
import { useLocationSearch } from './RouteOutlet';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';
import { followWorkspaceLink, marketplaceGuides, marketplaceInfoPages, marketplaceQuotePage, solarPackagesPath } from './navigation';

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

  if (!enquiry) return <article className="solar-guide solar-about">
    <header className="solar-guide-hero solar-about-hero">
      <div>
        <h1>{page.label}</h1>
        <p className="solar-about-lead">Plan solar around the way you use energy.</p>
        <p>Saumya Solar helps homes and businesses explore solar equipment, compare system options, and bring a clear brief to a vendor before buying.</p>
        <div className="solar-guide-actions">
          <a href={marketplaceQuotePage.path} onClick={followWorkspaceLink}>{marketplaceQuotePage.label}</a>
          <a href="/shop" onClick={followWorkspaceLink}>Browse products</a>
          {seller && <a href={solarPackagesPath(seller.slug)} onClick={followWorkspaceLink}>Browse solar packages</a>}
        </div>
      </div>
      <img src="/solar-rooftop.jpg" alt="Solar panels installed on a rooftop" />
    </header>

    <section aria-labelledby="about-system-heading">
      <h2 id="about-system-heading">What goes into a solar system?</h2>
      <ul className="solar-guide-options">
        <li><h3>Solar panels</h3><p>Panels turn sunlight into electricity. Available roof area, shade, and orientation help determine how much generation to expect.</p></li>
        <li><h3>Inverter and storage</h3><p>The inverter converts panel output into usable power. If backup matters, list the appliances you need to run and for how long before comparing batteries.</p></li>
        <li><h3>Mounting and installation</h3><p>The mounting system depends on your roof or ground surface. A site survey can check structure, access, shading, and cable routes before equipment is selected.</p></li>
      </ul>
    </section>

    <section className="solar-about-planning" aria-label="Plan your solar purchase">
      <div className="solar-guide-checklist">
        <h2>Before requesting a quote</h2>
        <ul>
          <li>Gather recent electricity bills and note when you use the most power.</li>
          <li>Identify possible panel locations and any obvious shade or access constraints.</li>
          <li>Decide whether your priority is reducing grid use, backup during outages, or both.</li>
          <li>Ask the vendor to itemize equipment, installation, warranties, and ongoing maintenance.</li>
        </ul>
      </div>
      <div className="solar-guide-checklist">
        <h2>Explore your options</h2>
        <p>Compare panel technologies and mounting choices before discussing system size and expected performance with your vendor.</p>
        <ul>
          {marketplaceGuides.map(guide => <li key={guide.route}>
            <a href={guide.path} onClick={followWorkspaceLink}>{guide.label}</a>
          </li>)}
        </ul>
      </div>
    </section>
  </article>;

  return <article className="solar-guide">
    <header className="solar-guide-hero">
      <h1>{page.label}</h1>
      <p>Ask about products, request a quotation, or arrange a site survey.</p>
    </header>
    <div className="solar-guide-checklist marketplace-enquiry">
      {seller
        ? lookupKey&&!currentPackage?.item
          ? currentPackage||(packageReference!==null&&!packageId)?<p role="alert">This package is unavailable. <a href={marketplaceQuotePage.path}>Send a general request instead</a>.</p>:<p role="status">Loading package details…</p>
          : <MarketplaceEnquiryForm key={seller.slug+":"+(lookupKey??"")} slug={seller.slug} vendorName={seller.name}
              item={currentPackage?.item&&{kind:'package',id:currentPackage.item.id,name:currentPackage.item.name,
                sku:currentPackage.item.sku,overview:currentPackage.item.description??`${currentPackage.item.systemCapacityKw} kW solar system`}}/>
        : sellerLoading ? <p role="status">Loading enquiry form…</p>
        : <p>Online enquiries are available when an online seller is configured. Please try again later.</p>}
    </div>
  </article>;
}
