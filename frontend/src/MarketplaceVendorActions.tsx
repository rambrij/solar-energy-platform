import { marketplaceMoney } from './marketplaceMoney';
import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import { followWorkspaceLink, marketplaceQuotePage } from './navigation';
import ProductArtwork, { type ProductImagePreview } from './ProductArtwork';

type PackageItem={productId:number;sku:string;name:string;quantity:number;componentRole?:string;unitPrice:number|null;taxRate:number|null};
type SolarPackage={
  id:number;sku:string;name:string;brand?:string;systemType?:'ON_GRID'|'OFF_GRID'|'HYBRID';
  batteryIncluded?:boolean;warrantySummary?:string;technicalSpecifications?:string;description?:string|null;
  systemCapacityKw:number;packagePrice:number|null;taxRate:number|null;inStock?:boolean;
  image?:ProductImagePreview|null;items?:PackageItem[];
};
const systemLabel=(type?:SolarPackage['systemType'])=>type==null||type==='ON_GRID'?'On-Grid':type==='OFF_GRID'?'Off-Grid':'Hybrid';
const roleLabel=(role:string)=>role.replaceAll('_',' ').toLowerCase().replace(/\b\w/g,char=>char.toUpperCase());

export default function MarketplaceVendorActions({ slug }: { slug: string }) {
  const [packages, setPackages] = useState<SolarPackage[]>();
  const [error, setError] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    setError(false);setPackages(undefined);
    marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages`).then(value => {
      if (!Array.isArray(value)) throw new Error('Invalid package list');
      if (active) setPackages(value);
    }).catch(() => { if (active) setError(true); });
    return () => { active = false; };
  }, [slug, retry]);
  return <div id="solar-packages" tabIndex={-1}>
    <section aria-label="Solar packages" className="catalogue-panel">
      <h1>Solar packages</h1>
      <p>Compare vendor-published grid-connected, battery-backed and hybrid rooftop systems. Final equipment selection, site suitability and warranty terms are confirmed in the vendor quotation.</p>
      {error ? <p role="alert">Solar packages could not be loaded. <button onClick={() => setRetry(value => value + 1)}>Retry</button></p>
        : !packages ? <p role="status">Loading solar packages…</p>
        : packages.length === 0 ? <p>This vendor has no published solar packages.</p>
        : <ul className="product-grid solar-package-grid">{packages.map(item => <li key={item.id} className="product-card solar-package-card">
          <ProductArtwork className="product-art" image={item.image} lazy/>
          <span className="eyebrow">{item.brand??'Unspecified brand'} · {systemLabel(item.systemType)}</span>
          <h2>{item.name}</h2>
          <p>{item.systemCapacityKw} kW system · {item.batteryIncluded?'Battery bank included':'No battery'}</p>
          {item.packagePrice != null && <p className="package-price">Package price: {marketplaceMoney(item.packagePrice)} {item.taxRate!=null?'+ '+item.taxRate+'% tax':''}</p>}
          <p role="status">{item.inStock?'Required components currently available':'Currently unavailable: one or more required components are out of stock'}</p>
          {item.description && <p>{item.description}</p>}
          <details>
            <summary>Package components and specifications</summary>
            <ul>{(item.items??[]).map(component=><li key={component.productId}>{roleLabel(component.componentRole??'ACCESSORY')}: {component.name} × {component.quantity}</li>)}</ul>
            <h3>Technical specifications</h3><p className="solar-package-specs">{item.technicalSpecifications||'The vendor will confirm the final model and site-specific electrical design in the quotation.'}</p>
            <h3>Warranty summary</h3><p>{item.warrantySummary||'Warranty coverage is subject to the exact panel, inverter and battery model warranty cards supplied with the system.'}</p>
          </details>
          <a href={marketplaceQuotePage.path+'?packageSku='+encodeURIComponent(item.sku)} onClick={followWorkspaceLink}>Ask this vendor about {item.name}</a>
        </li>)}</ul>}
    </section>
  </div>;
}
