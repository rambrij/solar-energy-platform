import {useEffect,useRef,useState} from 'react';
import {marketplaceApi} from './marketplaceApi';
type Vendor={id:number;slug:string;name:string};
type Directory={query:string;page:number;size:number;totalElements:number;totalPages:number;items:Vendor[]};
export default function VendorDirectory({selectedSlug}:{selectedSlug:string}){
 const [input,setInput]=useState(''),[query,setQuery]=useState(''),[page,setPage]=useState(0),[revision,setRevision]=useState(0),[directory,setDirectory]=useState<Directory>(),[busy,setBusy]=useState(true),[error,setError]=useState('');const generation=useRef(0);
 useEffect(()=>{
  const current=++generation.current;setDirectory(undefined);setBusy(true);setError('');const params=new URLSearchParams({q:query,page:String(page),size:'12'});
  marketplaceApi(`/api/v1/marketplace/directory?${params}`).then((value:Directory)=>{if(current===generation.current)setDirectory(value);}).catch(()=>{if(current===generation.current)setError('Vendor directory unavailable. Check your connection and retry.');}).finally(()=>{if(current===generation.current)setBusy(false);});
  return()=>{generation.current++;};
 },[query,page,revision]);
 return <div className="solar-directory">
 <section className="solar-market-hero" aria-labelledby="solar-market-title">
  <div className="solar-hero-copy">
   <h2 id="solar-market-title">Find the right solar setup.</h2>
   <p>Explore vendor storefronts for solar panels, inverters, batteries and installation essentials.</p>
   <a href="#vendor-directory" className="solar-hero-action">Browse solar vendors <span aria-hidden="true">↓</span></a>
  </div>
 </section>
 <section id="vendor-directory" className="vendor-directory" aria-labelledby="vendor-directory-title" aria-busy={busy}><div className="section-heading"><div><span className="eyebrow">Find your energy partner</span><h2 id="vendor-directory-title">Vendors</h2></div>{directory&&<span className="badge">{directory.totalElements} matching vendors</span>}</div>
 <form className="vendor-search" onSubmit={event=>{event.preventDefault();const next=input.trim();if(next.length>120)return;setQuery(next);setPage(0);setRevision(value=>value+1);}}><label>Search solar vendors<input id="marketplace-vendor-search" type="search" maxLength={120} value={input} disabled={busy} placeholder="Vendor name or storefront address" onChange={e=>setInput(e.target.value)}/></label><button disabled={busy}>Search vendors</button><button type="button" className="secondary" disabled={busy||(!input&&!query)} onClick={()=>{setInput('');setQuery('');setPage(0);setRevision(value=>value+1);}}>Clear vendor search</button></form>
 <p>Browse one vendor at a time. Searching or paging the directory does not change your cart. Visiting another storefront still requires explicit confirmation before switching an existing cart.</p>
 {busy&&<p role="status">Loading solar vendors...</p>}{error&&<><p role="alert">{error}</p><button className="secondary" onClick={()=>setRevision(value=>value+1)}>Retry vendor directory</button></>}
 {directory&&<><p role="status">{directory.totalElements} results{directory.query?` for “${directory.query}”`:''} · Sorted by vendor name</p>{!directory.items.length&&<div className="empty-state"><h3>No vendors found</h3><p>Try another vendor name or clear the search. Stores must be active to appear.</p></div>}<ul className="vendor-grid">{directory.items.map(vendor=><li key={vendor.id} className={vendor.slug===selectedSlug?'selected-vendor':''}><span className="vendor-monogram" aria-hidden="true">{vendor.name.slice(0,1)}</span><div><small>Solar energy vendor</small><a href={`/vendors/${encodeURIComponent(vendor.slug)}`} aria-current={vendor.slug===selectedSlug?'page':undefined}>{vendor.name}</a></div><span aria-hidden="true">↗</span></li>)}</ul><nav className="catalogue-pagination" aria-label="Vendor directory pages"><button type="button" className="secondary" disabled={busy||directory.page===0} onClick={()=>setPage(directory.page-1)}>Previous vendors</button><span>Page {directory.page+1} of {Math.max(1,directory.totalPages)}</span><button type="button" disabled={busy||directory.page>=directory.totalPages-1||directory.page>=10000} onClick={()=>setPage(directory.page+1)}>Next vendors</button></nav><p className="bill-hint">Directory listings do not guarantee stock, payment readiness or installation/service availability. Check the chosen storefront.</p></>}
 </section></div>;
}
