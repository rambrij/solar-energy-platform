import { marketplaceMoney } from './marketplaceMoney';
import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import { followWorkspaceLink, marketplaceQuotePage } from './navigation';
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
const detailId=(path:string)=>{const match=/^\/shop\/solar-packages\/([1-9][0-9]*)$/.exec(path);if(!match)return undefined;const id=Number(match[1]);return Number.isSafeInteger(id)?id:undefined;};

export default function MarketplaceVendorActions({slug,vendorName,canShop=false,disabled=false,pendingPackageIds,onAdd,onBuyNow}:Props) {
  const path=usePathname();
  const selectedId=detailId(path);
  const [packages,setPackages]=useState<SolarPackage[]>();
  const [detail,setDetail]=useState<SolarPackage>();
  const [error,setError]=useState('');
  const [retry,setRetry]=useState(0);
  const [quantity,setQuantity]=useState(1);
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
  const viewLink=(item:SolarPackage)=>`/shop/solar-packages/${item.id}`;

  if(selectedId!==undefined){
    return <div id="solar-package-detail" tabIndex={-1}>
      <section className="catalogue-panel solar-package-detail" aria-label="Solar package details" aria-busy={loading}>
        <a href="/shop/solar-packages" onClick={followWorkspaceLink}>← Back to solar packages</a>
        {error?<div role="alert"><h1>Solar package unavailable</h1><p>{error}</p><button className="secondary" onClick={()=>setRetry(value=>value+1)}>Retry</button></div>
        :!detail?<p role="status">Loading solar package details…</p>
        :<>
          <div className="solar-package-detail-layout">
            <ProductArtwork className="detail-visual" image={detail.image}/>
            <div className="solar-package-detail-info">
              <span className="eyebrow">{detail.brand??'Solar system'} · {systemLabel(detail.systemType)}</span>
              <h1>{detail.name}</h1>
              <p>{detail.systemCapacityKw} kW system · {detail.batteryIncluded?'Battery bank included':'No battery included'}</p>
              <p className="package-price">{detail.packagePrice==null?'Price unavailable':`Package price: ${marketplaceMoney(detail.packagePrice)}`}{detail.taxRate!=null?` + ${detail.taxRate}% tax`:''}</p>
              <p role="status">{detail.inStock?'Required components available for one system':'Currently unavailable: one or more required components are out of stock'}</p>
              <p>Sold by {vendorName??slug}. Checkout rechecks the package, component publication and inventory at the selected vendor.</p>
              {detail.description&&<p>{detail.description}</p>}
              <dl className="product-facts">
                <div><dt>Package SKU</dt><dd>{detail.sku}</dd></div>
                <div><dt>System type</dt><dd>{systemLabel(detail.systemType)}</dd></div>
                <div><dt>System capacity</dt><dd>{detail.systemCapacityKw} kW</dd></div>
                <div><dt>Battery</dt><dd>{detail.batteryIncluded?'Included':'Not included'}</dd></div>
              </dl>
              {detail.technicalSpecifications&&<><h2>Technical specifications</h2><p className="solar-package-specs">{detail.technicalSpecifications}</p></>}
              <h2>Included components</h2>
              <ul className="solar-package-components">{(detail.items??[]).map(component=><li key={component.productId}><strong>{roleLabel(component.componentRole??'ACCESSORY')}</strong>: {component.name} × {component.quantity}</li>)}</ul>
              <h2>Warranty</h2><p>{detail.warrantySummary||'Warranty coverage is confirmed against the supplied manufacturer warranty cards.'}</p>
              {canShop&&<div className="solar-package-purchase">
                <label>Quantity<input aria-label="Quantity" type="number" min="1" max="10000" value={quantity} disabled={disabled} onChange={event=>setQuantity(Number(event.target.value))}/></label>
                <div className="product-detail-actions">
                  {onAdd&&<button type="button" disabled={disabled||pendingPackageIds?.has(detail.id)||!detail.inStock||!validQuantity} onClick={()=>onAdd(detail,quantity)}>Add to Cart</button>}
                  {onBuyNow&&<button type="button" className="detail-buy-now" disabled={disabled||pendingPackageIds?.has(detail.id)||!detail.inStock||!validQuantity} onClick={()=>onBuyNow(detail,quantity)}>Buy Now</button>}
                </div>
              </div>}
              {!canShop&&<p>Sign in with a global customer account to add this package to your cart.</p>}
              <a href={marketplaceQuotePage.path+'?packageSku='+encodeURIComponent(detail.sku)} onClick={followWorkspaceLink}>Ask this vendor about this package</a>
            </div>
          </div>
        </>}
      </section>
    </div>;
  }

  return <div id="solar-packages" tabIndex={-1}>
    <section aria-label="Solar packages" className="catalogue-panel">
      <h1>Solar packages</h1>
      <p>Compare vendor-published on-grid, off-grid and hybrid systems. Final equipment selection, site suitability and warranty terms are confirmed by the vendor.</p>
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
          <a className="secondary" href={viewLink(item)} onClick={followWorkspaceLink}>View details</a>
          {canShop&&<div className="product-action-group">
            {onAdd&&<button type="button" disabled={disabled||pendingPackageIds?.has(item.id)||!item.inStock} onClick={()=>onAdd(item,1)}>Add to Cart</button>}
            {onBuyNow&&<button type="button" className="secondary product-buy-now" disabled={disabled||pendingPackageIds?.has(item.id)||!item.inStock} onClick={()=>onBuyNow(item,1)}>Buy Now</button>}
          </div>}
          <details>
            <summary>Package components and specifications</summary>
            <ul>{(item.items??[]).map(component=><li key={component.productId}>{roleLabel(component.componentRole??'ACCESSORY')}: {component.name} × {component.quantity}</li>)}</ul>
            <h3>Technical specifications</h3><p className="solar-package-specs">{item.technicalSpecifications||'The vendor will confirm the final model and site-specific electrical design in the quotation.'}</p>
            <h3>Warranty summary</h3><p>{item.warrantySummary||'Warranty coverage is confirmed against the supplied manufacturer warranty cards.'}</p>
          </details>
          <a href={marketplaceQuotePage.path+'?packageSku='+encodeURIComponent(item.sku)} onClick={followWorkspaceLink}>Ask this vendor about this package</a>
        </li>)}</ul>}
    </section>
  </div>;
}
