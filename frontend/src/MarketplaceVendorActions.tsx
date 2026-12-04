import { marketplaceMoney } from './marketplaceMoney';
import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import { followWorkspaceLink, marketplaceQuotePage, solarPackageDetailId, solarPackagesPath } from './navigation';
import { usePathname } from './RouteOutlet';
import ProductArtwork, { type ProductImagePreview } from './ProductArtwork';

export type PackageItem={productId:number;sku:string;name:string;quantity:number;componentRole?:string;unitPrice:number|null;taxRate:number|null};
export type SolarPackage={
  id:number;sku:string;name:string;brand?:string;systemType:'ON_GRID'|'OFF_GRID'|'HYBRID';
  batteryIncluded:boolean;warrantySummary?:string;technicalSpecifications?:string;description?:string|null;
  systemCapacityKw:number;packagePrice:number|null;taxRate:number|null;inStock:boolean;version:number;
  image?:ProductImagePreview|null;items:PackageItem[];
};
type Props={
  slug:string;vendorName?:string;canShop?:boolean;disabled?:boolean;pendingPackageIds?:ReadonlySet<number>;
  onAdd?:(item:SolarPackage,quantity:number)=>void;
  onBuyNow?:(item:SolarPackage,quantity:number)=>void;
};
const systemLabel=(type?:SolarPackage['systemType'])=>type==='ON_GRID'?'On-Grid':type==='OFF_GRID'?'Off-Grid':'Hybrid';
const roleLabel=(role:string)=>role.replaceAll('_',' ').toLowerCase().split(' ').filter(Boolean).map(word=>word.charAt(0).toUpperCase()+word.slice(1)).join(' ');

export default function MarketplaceVendorActions({slug,vendorName,canShop=false,disabled=false,pendingPackageIds,onAdd,onBuyNow}:Props) {
  const path=usePathname();
  const selectedId=solarPackageDetailId(path);
  const [packages,setPackages]=useState<SolarPackage[]>();
  const [detail,setDetail]=useState<SolarPackage>();
  const [error,setError]=useState('');
  const [retry,setRetry]=useState(0);
  const [quantity,setQuantity]=useState(1);
  const [activeDetailTab,setActiveDetailTab]=useState<'overview'|'package'|'engineering'|'peace'>('overview');
  const loading=selectedId!==undefined?!detail&&!error:!packages&&!error;
  useEffect(() => {
    let active = true;
    setError('');setPackages(undefined);setDetail(undefined);setQuantity(1);
    const endpoint=selectedId===undefined
      ?`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages`
      :`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages/${selectedId}`;
    marketplaceApi(endpoint).then(value => {
      if(!active)return;
      if(selectedId===undefined){
        if(!Array.isArray(value))throw new Error('Invalid package list');
        setPackages(value);
      }else{
        if(!value||typeof value!=='object'||Number(value.id)!==selectedId)throw new Error('Invalid package detail');
        setDetail(value);
      }
    }).catch(() => { if (active) setError('Solar packages could not be loaded.'); });
    return () => { active = false; };
  }, [slug, retry, selectedId]);
  const validQuantity=Number.isInteger(quantity)&&quantity>=1&&quantity<=10000;
  const packagesPath = solarPackagesPath(slug);

  if(selectedId!==undefined){
    return <div id="solar-package-detail" className="solar-package-detail-page" tabIndex={-1}>
      <section className="catalogue-panel solar-package-detail" aria-label="Solar package details" aria-busy={loading}>
        <div className="solar-package-detail-toolbar">
          <a className="solar-package-back-link" href={packagesPath} onClick={followWorkspaceLink}>
            <span aria-hidden="true">←</span> Back to solar packages
          </a>
          {detail&&!error&&<span className="solar-package-reference">Package SKU · {detail.sku}</span>}
        </div>
        {error?<div className="solar-package-state" role="alert"><h1>Solar package unavailable</h1><p>{error}</p><button className="secondary" onClick={()=>setRetry(value=>value+1)}>Retry</button></div>
        :!detail?<div className="solar-package-state" role="status"><span className="solar-package-loading-mark" aria-hidden="true"/><p>Loading solar package details…</p></div>
        :<>
          <div className="solar-package-detail-layout">
            <div className="solar-package-gallery-column">
              <ProductArtwork className="detail-visual solar-package-detail-art" image={detail.image}/>
              <div className="solar-package-gallery-note">
                <span>Vendor-published solar package</span>
                <strong>{vendorName??slug}</strong>
              </div>
            </div>
            <div className="solar-package-detail-info">
              <div className="solar-package-badges">
                <span className="solar-package-pill">{systemLabel(detail.systemType)} system</span>
                <span className="solar-package-pill">{detail.systemCapacityKw} kW capacity</span>
                {detail.batteryIncluded&&<span className="solar-package-pill solar-package-pill-accent">Battery included</span>}
              </div>
              <span className="eyebrow">{detail.brand??'Solar system'}</span>
              <h1>{detail.name}</h1>
              {detail.description&&<p className="solar-package-description">{detail.description}</p>}
              <div className="solar-package-stock-status" data-available={detail.inStock?'true':'false'} role="status">
                <span className="solar-package-stock-dot" aria-hidden="true"/>
                <span>
                  <strong>{detail.inStock?'Available for purchase':'Currently unavailable'}</strong>
                  <small>{detail.inStock?'Required components available for one system':'One or more required components are out of stock'}</small>
                </span>
              </div>
              <section className="solar-package-purchase-card" aria-label="Purchase options">
                <p className="package-price">
                  Package price: {detail.packagePrice==null?'Price unavailable':marketplaceMoney(detail.packagePrice)}{detail.taxRate!=null?` + ${detail.taxRate}% tax`:''}
                </p>
                <p className="solar-package-price-note">The final amount and component availability are rechecked at checkout.</p>
                <p className="solar-package-seller-copy">Sold by {vendorName??slug}. Checkout rechecks the package, component publication and inventory at the selected vendor.</p>
                {canShop?<div className="solar-package-purchase">
                  <label>Quantity
                    <input aria-label="Quantity" type="number" min="1" max="10000" value={quantity} disabled={disabled} onChange={event=>setQuantity(Number(event.target.value))}/>
                  </label>
                  <div className="product-detail-actions">
                    {onAdd&&<button type="button" disabled={disabled||pendingPackageIds?.has(detail.id)||!detail.inStock||!validQuantity} onClick={()=>onAdd(detail,quantity)}>Add to Cart</button>}
                    {onBuyNow&&<button type="button" className="detail-buy-now" disabled={disabled||pendingPackageIds?.has(detail.id)||!detail.inStock||!validQuantity} onClick={()=>onBuyNow(detail,quantity)}>Buy Now</button>}
                  </div>
                </div>:<div className="solar-package-guest-note">
                  <strong>Interested in this system?</strong>
                  <p>Sign in with a global customer account to add this package to your cart.</p>
                </div>}
                <a className="solar-package-quote-link" href={marketplaceQuotePage.path+'?packageSku='+encodeURIComponent(detail.sku)} onClick={followWorkspaceLink}>Ask this vendor about this package</a>
              </section>
            </div>
          </div>
          <div className="solar-package-detail-sections">
            <div className="solar-package-tabs" role="tablist" aria-label="Solar package information">
              <button type="button" role="tab" id="solar-package-tab-overview" aria-controls="solar-package-panel-overview" aria-selected={activeDetailTab==='overview'} tabIndex={activeDetailTab==='overview'?0:-1} onClick={()=>setActiveDetailTab('overview')}>System overview</button>
              <button type="button" role="tab" id="solar-package-tab-package" aria-controls="solar-package-panel-package" aria-selected={activeDetailTab==='package'} tabIndex={activeDetailTab==='package'?0:-1} onClick={()=>setActiveDetailTab('package')}>What's in the package</button>
              <button type="button" role="tab" id="solar-package-tab-engineering" aria-controls="solar-package-panel-engineering" aria-selected={activeDetailTab==='engineering'} tabIndex={activeDetailTab==='engineering'?0:-1} onClick={()=>setActiveDetailTab('engineering')}>Engineering details</button>
              <button type="button" role="tab" id="solar-package-tab-peace" aria-controls="solar-package-panel-peace" aria-selected={activeDetailTab==='peace'} tabIndex={activeDetailTab==='peace'?0:-1} onClick={()=>setActiveDetailTab('peace')}>Peace of mind</button>
            </div>
            <section className="solar-package-detail-card solar-package-tab-panel" role="tabpanel" id={`solar-package-panel-${activeDetailTab}`} aria-labelledby={`solar-package-tab-${activeDetailTab}`}>
              {activeDetailTab==='overview'&&<>
                <header><span className="eyebrow">At a glance</span><h2>System overview</h2></header>
                <dl className="product-facts">
                  <div><dt>Package SKU</dt><dd>{detail.sku}</dd></div>
                  <div><dt>System type</dt><dd>{systemLabel(detail.systemType)}</dd></div>
                  <div><dt>System capacity</dt><dd>{detail.systemCapacityKw} kW</dd></div>
                  <div><dt>Battery</dt><dd>{detail.batteryIncluded?'Included':'Not included'}</dd></div>
                </dl>
                {detail.description&&<p className="solar-package-tab-description">{detail.description}</p>}
              </>}
              {activeDetailTab==='package'&&<>
                <header><span className="eyebrow">Included equipment</span><h2>What's in the package</h2></header>
                {(detail.items??[]).length>0?<ul className="solar-package-components">{(detail.items??[]).map(component=><li key={component.productId}>
                  <span><strong>{roleLabel(component.componentRole??'ACCESSORY')}</strong><small>{component.name}</small></span>
                  <span className="solar-package-component-quantity">Qty {component.quantity}</span>
                </li>)}</ul>:<p>Component details have not been provided for this package.</p>}
              </>}
              {activeDetailTab==='engineering'&&<>
                <header><span className="eyebrow">System specifications</span><h2>Engineering details</h2></header>
                {detail.technicalSpecifications?<p className="solar-package-specs">{detail.technicalSpecifications}</p>:<p>Engineering specifications have not been provided for this package.</p>}
                <dl className="product-facts">
                  <div><dt>System type</dt><dd>{systemLabel(detail.systemType)}</dd></div>
                  <div><dt>Rated capacity</dt><dd>{detail.systemCapacityKw} kW</dd></div>
                  <div><dt>Battery configuration</dt><dd>{detail.batteryIncluded?'Included':'Not included'}</dd></div>
                </dl>
              </>}
              {activeDetailTab==='peace'&&<>
                <header><span className="eyebrow">Support & coverage</span><h2>Peace of mind</h2></header>
                <h3>Warranty</h3>
                <p>{detail.warrantySummary||'Warranty coverage is confirmed against the supplied manufacturer warranty cards.'}</p>
                <p className="solar-package-tab-note">Final site suitability, installation scope and warranty terms are confirmed by the selected vendor.</p>
              </>}
            </section>
          </div>
        </>}
      </section>
    </div>;
  }

  return <div id="solar-packages" tabIndex={-1}>
    <section aria-label="Solar packages" className="catalogue-panel">
      <h1>Solar packages</h1>
      <p>Compare vendor-published on-grid, off-grid and hybrid systems. Final equipment selection, site suitability and warranty terms are confirmed by the vendor.</p>
      {error ? <p role="alert">Solar packages could not be loaded. <button onClick={() => setRetry(value => value+1)}>Retry</button></p>
        : !packages ? <p role="status">Loading solar packages…</p>
        : packages.length === 0 ? <p>This vendor has no published solar packages.</p>
        : <ul className="product-grid solar-package-grid">{packages.map(item => <li key={item.id} className="product-card solar-package-card">
          <ProductArtwork className="product-art" image={item.image} lazy/>
          <h3>{item.name}</h3>
          <a className="secondary" href={`${packagesPath}/${item.id}`} onClick={followWorkspaceLink}>View details</a>
          {canShop&&<div className="product-action-group">
            {onAdd&&<button type="button" disabled={disabled||pendingPackageIds?.has(item.id)||!item.inStock} onClick={()=>onAdd(item,1)}>Add to Cart</button>}
            {onBuyNow&&<button type="button" className="secondary product-buy-now" disabled={disabled||pendingPackageIds?.has(item.id)||!item.inStock} onClick={()=>onBuyNow(item,1)}>Buy Now</button>}
          </div>}
        </li>)}</ul>}
    </section>
  </div>;
}
