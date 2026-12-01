import {useEffect,useState} from 'react';
import {vendorApi,vendorUpload} from './api';
import {authenticatedFetch,useSession} from './session';

type Product={id:number;sku:string;name:string;published:boolean;price:number|null;taxRate:number|null};
type PackageItem={productId:number;sku:string;name:string;quantity:number;componentRole:string;unitPrice:number|null;taxRate:number|null;
 ratedPowerWatts:number|null;maxPvArrayWatts:number|null;batteryBusVoltageV:number|null;nominalCapacityWh:number|null;datasheetUrl:string|null};
type ComponentSpec={ratedPowerWatts:string;maxPvArrayWatts:string;batteryBusVoltageV:string;nominalCapacityWh:string;datasheetUrl:string};
const emptyComponentSpec:ComponentSpec={ratedPowerWatts:'',maxPvArrayWatts:'',batteryBusVoltageV:'',nominalCapacityWh:'',datasheetUrl:''};
type SolarPackage={id:number;sku:string;name:string;brand:string;systemType:string;batteryIncluded:boolean;warrantySummary:string;technicalSpecifications:string;description:string|null;systemCapacityKw:number;packagePrice:number|null;taxRate:number|null;published:boolean;version:number;items:PackageItem[]};
type Image={id:string;contentType:string;byteSize:number;sha256:string;altText:string;createdAt:string;url:string};
type Page<T>={items:T[];page:number;totalPages:number;totalElements:number};
const empty={sku:'',name:'',brand:'',systemType:'ON_GRID',batteryIncluded:false,warrantySummary:'',technicalSpecifications:'',description:'',capacity:'3.000',price:'0.00',tax:'5.00',published:false,reason:''};
const componentRoles=['PANEL','ON_GRID_INVERTER','OFF_GRID_PCU','HYBRID_INVERTER','BATTERY','ACDB','DCDB','DC_CABLE','AC_CABLE','MC4_CONNECTOR','EARTHING_KIT','LIGHTNING_ARRESTER','MOUNTING_STRUCTURE','INSTALLATION_ACCESSORY','ACCESSORY'];

function VendorImagePreview({productId,image}: {productId:string;image:Image}) {
 const [preview,setPreview]=useState('');
 const [failed,setFailed]=useState(false);
 useEffect(()=>{
  const controller=new AbortController();
  let objectUrl:string|undefined;
  (async()=>{
   try {
    const response=await authenticatedFetch(`/api/v1/vendor/products/${encodeURIComponent(productId)}/images/${encodeURIComponent(image.id)}`,{
     method:'GET',cache:'no-store',signal:controller.signal
    });
    if(!response.ok)throw new Error('Image preview could not be loaded.');
    const blob=await response.blob();
    if(controller.signal.aborted)return;
    objectUrl=URL.createObjectURL(blob);
    setPreview(objectUrl);
   } catch {
    if(!controller.signal.aborted)setFailed(true);
   }
  })();
  return ()=>{
   controller.abort();
   if(objectUrl)URL.revokeObjectURL(objectUrl);
  };
 },[productId,image.id]);
 if(failed)return <span>Preview unavailable{image.altText?': '+image.altText:''}</span>;
 if(!preview)return <span role="status">Loading image preview…</span>;
 return <img src={preview} alt={image.altText} width="112"/>;
}

export default function SolarPackageManager(){
 const {account}=useSession();
 const has=(permission:string)=>!!account?.permissions.includes(permission);
 const [products,setProducts]=useState<Product[]>([]),[packages,setPackages]=useState<SolarPackage[]>([]);
 const [selected,setSelected]=useState<SolarPackage>(),[form,setForm]=useState(empty),[quantities,setQuantities]=useState<Record<number,string>>({}),[componentRolesByProduct,setComponentRolesByProduct]=useState<Record<number,string>>({}),[componentSpecs,setComponentSpecs]=useState<Record<number,ComponentSpec>>({});
 const [imageProduct,setImageProduct]=useState(''),[images,setImages]=useState<Image[]>([]),[file,setFile]=useState<File>(),[alt,setAlt]=useState(''),[imageReason,setImageReason]=useState('');
 const [busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState(''),[showEditor,setShowEditor]=useState(false),[showImageUpload,setShowImageUpload]=useState(false);
 const canView=has('PRODUCT_VIEW'),canCreate=has('PRODUCT_CREATE')&&has('PRICE_UPDATE'),canUpdate=has('PRODUCT_UPDATE');
 useEffect(()=>{if(canView)void load();},[canView]);
 async function load(){
  setBusy(true);setError('');
  try{
   const [productPage,packagePage]=await Promise.all([vendorApi('/products?page=0&size=100'),vendorApi('/packages?page=0&size=100')]);
   setProducts((productPage as Page<Product>).items);setPackages((packagePage as Page<SolarPackage>).items);
  }catch(e){setError((e as Error).message||'Catalogue data could not be loaded.');}
  finally{setBusy(false);}
 }
 function choose(pkg?:SolarPackage){
  setSelected(pkg);setShowEditor(true);
  setForm(pkg?{sku:pkg.sku,name:pkg.name,brand:pkg.brand,systemType:pkg.systemType,batteryIncluded:pkg.batteryIncluded,
   warrantySummary:pkg.warrantySummary,technicalSpecifications:pkg.technicalSpecifications,description:pkg.description??'',
   capacity:String(pkg.systemCapacityKw),price:pkg.packagePrice==null?'':String(pkg.packagePrice),tax:pkg.taxRate==null?'':String(pkg.taxRate),
   published:pkg.published,reason:''}:empty);
  setQuantities(pkg?Object.fromEntries(pkg.items.map(item=>[item.productId,String(item.quantity)])):{});
  setComponentRolesByProduct(pkg?Object.fromEntries(pkg.items.map(item=>[item.productId,item.componentRole])):{});
  setComponentSpecs(pkg?Object.fromEntries(pkg.items.map(item=>[item.productId,{
   ratedPowerWatts:item.ratedPowerWatts==null?'':String(item.ratedPowerWatts),
   maxPvArrayWatts:item.maxPvArrayWatts==null?'':String(item.maxPvArrayWatts),
   batteryBusVoltageV:item.batteryBusVoltageV==null?'':String(item.batteryBusVoltageV),
   nominalCapacityWh:item.nominalCapacityWh==null?'':String(item.nominalCapacityWh),
   datasheetUrl:item.datasheetUrl??''
  }])):{});
 }
 async function save(){
  if(!selected&&!canCreate)return;
  if(selected&&!canUpdate)return;
  const items=Object.entries(quantities).filter(([,q])=>Number(q)>0).map(([id,q])=>{
   const spec=componentSpecs[Number(id)]??emptyComponentSpec;
   return {productId:Number(id),quantity:Number(q),componentRole:componentRolesByProduct[Number(id)]??'ACCESSORY',
    ratedPowerWatts:spec.ratedPowerWatts||null,maxPvArrayWatts:spec.maxPvArrayWatts||null,
    batteryBusVoltageV:spec.batteryBusVoltageV?Number(spec.batteryBusVoltageV):null,
    nominalCapacityWh:spec.nominalCapacityWh||null,datasheetUrl:spec.datasheetUrl.trim()||null};
  });
  if(!items.length){setError('Select at least one product and quantity.');return;}
  const body={sku:form.sku.trim(),name:form.name.trim(),brand:form.brand.trim(),systemType:form.systemType,
   batteryIncluded:form.batteryIncluded,warrantySummary:form.warrantySummary.trim(),
   technicalSpecifications:form.technicalSpecifications.trim(),description:form.description.trim()||null,
   systemCapacityKw:form.capacity,packagePrice:form.price,taxRate:form.tax,published:form.published,
   expectedVersion:selected?.version??0,reason:form.reason.trim(),items};
  setBusy(true);setError('');setNotice('');
  try{
   await vendorApi(selected?'/packages/'+selected.id:'/packages',selected?'PUT':'POST',body);
   setNotice(selected?'Solar package updated.':'Solar package created.');choose();setShowEditor(false);await load();
  }catch(e){setError((e as Error).message||'Solar package could not be saved.');}
  finally{setBusy(false);}
 }
 async function loadImages(productId:string){
  setImageProduct(productId);setImages([]);setShowImageUpload(false);
  if(!productId)return;
  setBusy(true);setError('');
  try{setImages(await vendorApi(`/products/${encodeURIComponent(productId)}/images`));}
  catch(e){setError((e as Error).message||'Product images could not be loaded.');}
  finally{setBusy(false);}
 }
 async function uploadImage(){
  if(!canUpdate||!imageProduct||!file||!imageReason.trim())return;
  setBusy(true);setError('');setNotice('');
  try{
   await vendorUpload(`/products/${encodeURIComponent(imageProduct)}/images`,file,alt,imageReason.trim());
   setNotice('Product image uploaded.');setFile(undefined);setAlt('');setImageReason('');setShowImageUpload(false);
   await loadImages(imageProduct);
  }catch(e){setError((e as Error).message||'Product image upload failed.');}
  finally{setBusy(false);}
 }
 async function deactivateImage(imageId:string){
  if(!canUpdate||!imageProduct)return;
  setBusy(true);setError('');
  try{
   await vendorApi(`/products/${encodeURIComponent(imageProduct)}/images/${encodeURIComponent(imageId)}`,'DELETE',{reason:'Removed from the vendor product gallery'});
   setImages(current=>current.filter(image=>image.id!==imageId));setNotice('Image removed from the active gallery.');
  }catch(e){setError((e as Error).message||'Image could not be removed.');}
  finally{setBusy(false);}
 }
 if(!canView&&!canCreate&&!canUpdate)return <section aria-label="Solar package management"><h2>Solar packages & product images</h2><p>Catalogue permissions are required to manage solar packages or product images.</p></section>;
 return <section id="solar-package-management" aria-label="Solar package and product image management" aria-busy={busy}>
  <h2>Solar packages & product images</h2>
  <p>Build vendor-owned solar system packages from products in this tenant catalogue. Product images are stored in tenant-scoped object storage.</p>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  <div className="pagination-controls"><button type="button" disabled={busy||!canView} onClick={()=>void load()}>Refresh packages and products</button>{canCreate&&<button type="button" disabled={busy} onClick={()=>choose()}>New solar package</button>}</div>
  <h3>Existing packages</h3>
  {!packages.length&&<p>No solar packages have been created yet.</p>}
  <ul>{packages.map(pkg=><li key={pkg.id}><strong>{pkg.name}</strong> — {pkg.sku} — {pkg.systemCapacityKw} kW — {pkg.published?'Published':'Unpublished'} {pkg.packagePrice!=null?'— ₹'+pkg.packagePrice:''}
   {canUpdate&&<button type="button" disabled={busy} onClick={()=>choose(pkg)}>Edit package {pkg.name}</button>}</li>)}</ul>
  {showEditor&&<form onSubmit={event=>{event.preventDefault();void save();}}>
   <h3>{selected?'Edit solar package':'Create solar package'}</h3>
   <fieldset disabled={busy||(!selected&&!canCreate)||(!!selected&&!canUpdate)}>
    <label>Package name<input required maxLength={160} value={form.name} onChange={e=>setForm(v=>({...v,name:e.target.value}))}/></label>
    <label>Package SKU<input required maxLength={80} value={form.sku} onChange={e=>setForm(v=>({...v,sku:e.target.value}))}/></label>
    <label>Brand<input required maxLength={120} value={form.brand} onChange={e=>setForm(v=>({...v,brand:e.target.value}))}/></label>
    <label>System type<select value={form.systemType} onChange={e=>setForm(v=>({...v,systemType:e.target.value,batteryIncluded:e.target.value!=='ON_GRID'}))}><option value="ON_GRID">On-Grid (no battery)</option><option value="OFF_GRID">Off-Grid (battery)</option><option value="HYBRID">Hybrid (battery)</option></select></label>
    <label><input type="checkbox" checked={form.batteryIncluded} disabled={form.systemType==='ON_GRID'} onChange={e=>setForm(v=>({...v,batteryIncluded:e.target.checked}))}/>Battery bank included</label>
    <label>System capacity (kW)<input required type="number" min="0.001" step="0.001" value={form.capacity} onChange={e=>setForm(v=>({...v,capacity:e.target.value}))}/></label>
    <label>Package price before tax (INR)<input required type="number" min="0" step="0.01" disabled={!has('PRICE_UPDATE')} value={form.price} onChange={e=>setForm(v=>({...v,price:e.target.value}))}/></label>
    <label>Tax rate (%)<input required type="number" min="0" max="100" step="0.01" disabled={!has('PRICE_UPDATE')} value={form.tax} onChange={e=>setForm(v=>({...v,tax:e.target.value}))}/></label>
    <label>Package description<textarea maxLength={2000} value={form.description} onChange={e=>setForm(v=>({...v,description:e.target.value}))}/></label>
    <label>Warranty summary<textarea required maxLength={1000} value={form.warrantySummary} onChange={e=>setForm(v=>({...v,warrantySummary:e.target.value}))}/></label>
    <label>Technical specifications<textarea required maxLength={4000} value={form.technicalSpecifications} onChange={e=>setForm(v=>({...v,technicalSpecifications:e.target.value}))}/></label>
    <fieldset><legend>Package components</legend>
     {products.map(product=>{
      const spec=componentSpecs[product.id]??emptyComponentSpec;
      const updateSpec=(key:keyof ComponentSpec,value:string)=>setComponentSpecs(current=>({...current,[product.id]:{...(current[product.id]??emptyComponentSpec),[key]:value}}));
      return <div key={product.id} className="package-component-editor">
       <label>{product.name} ({product.sku}) <input aria-label={'Quantity '+product.name} type="number" min="0" max="10000" value={quantities[product.id]??''} onChange={e=>setQuantities(v=>({...v,[product.id]:e.target.value}))}/></label>
       <label>Component role for {product.name}<select aria-label={'Component role for '+product.name} value={componentRolesByProduct[product.id]??'ACCESSORY'} onChange={e=>setComponentRolesByProduct(v=>({...v,[product.id]:e.target.value}))}>{componentRoles.map(role=><option value={role} key={role}>{role.replaceAll('_',' ')}</option>)}</select></label>
       <label>Rated power (W) for {product.name}<input type="number" min="0" step="0.01" aria-label={'Rated power watts '+product.name} value={spec.ratedPowerWatts} onChange={e=>updateSpec('ratedPowerWatts',e.target.value)}/></label>
       <label>Maximum PV array (W) for {product.name}<input type="number" min="0" step="0.01" aria-label={'Maximum PV array watts '+product.name} value={spec.maxPvArrayWatts} onChange={e=>updateSpec('maxPvArrayWatts',e.target.value)}/></label>
       <label>Battery bus voltage (V) for {product.name}<input type="number" min="0" step="1" aria-label={'Battery bus voltage '+product.name} value={spec.batteryBusVoltageV} onChange={e=>updateSpec('batteryBusVoltageV',e.target.value)}/></label>
       <label>Nominal capacity (Wh) for {product.name}<input type="number" min="0" step="0.01" aria-label={'Nominal capacity Wh '+product.name} value={spec.nominalCapacityWh} onChange={e=>updateSpec('nominalCapacityWh',e.target.value)}/></label>
       <label>Manufacturer product/datasheet reference URL for {product.name}<input type="url" maxLength={512} aria-label={'Datasheet URL '+product.name} value={spec.datasheetUrl} onChange={e=>updateSpec('datasheetUrl',e.target.value)}/></label>
      </div>;
     })}
    </fieldset>
    <label><input type="checkbox" checked={form.published} onChange={e=>setForm(v=>({...v,published:e.target.checked}))}/>Publish package in the vendor storefront</label>
    <label>Change reason<input required maxLength={250} value={form.reason} onChange={e=>setForm(v=>({...v,reason:e.target.value}))}/></label>
    <button disabled={busy||!form.sku.trim()||!form.name.trim()||!form.reason.trim()||!Object.values(quantities).some(q=>Number(q)>0)}>Save solar package</button>
   </fieldset>
   <button type="button" className="secondary" disabled={busy} onClick={()=>{setShowEditor(false);setSelected(undefined);}}>Cancel</button>
  </form>}
  <hr/>
  <h3>Product image gallery</h3>
  <label>Select product<select disabled={busy} value={imageProduct} onChange={e=>void loadImages(e.target.value)}><option value="">Choose a product</option>{products.map(product=><option key={product.id} value={product.id}>{product.name} ({product.sku})</option>)}</select></label>
  {imageProduct&&<><ul>{images.map(image=><li key={image.id}><VendorImagePreview productId={imageProduct} image={image}/><span>{image.contentType} · {Math.round(image.byteSize/1024)} KB</span>{canUpdate&&<button type="button" disabled={busy} onClick={()=>void deactivateImage(image.id)}>Remove image</button>}</li>)}</ul>
   {canUpdate&&!showImageUpload&&<button type="button" disabled={busy} onClick={()=>setShowImageUpload(true)}>Add product image</button>}
   {canUpdate&&showImageUpload&&<form onSubmit={event=>{event.preventDefault();void uploadImage();}}>
    <label>Product image (PNG, JPEG or WebP, max 5 MB)<input type="file" accept="image/png,image/jpeg,image/webp" onChange={e=>setFile(e.target.files?.[0])}/></label>
    <label>Image description<input maxLength={180} value={alt} onChange={e=>setAlt(e.target.value)}/></label>
    <label>Upload reason<input required maxLength={250} value={imageReason} onChange={e=>setImageReason(e.target.value)}/></label>
    <button disabled={busy||!canUpdate||!file||!imageReason.trim()}>Upload product image</button>
    <button type="button" className="secondary" disabled={busy} onClick={()=>setShowImageUpload(false)}>Cancel</button>
   </form>}
  </>}
 </section>;
}
