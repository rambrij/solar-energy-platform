import { marketplaceMoney } from './marketplaceMoney';
import { useEffect, useRef, useState } from 'react';
import { marketplaceApi, MarketplaceError } from './marketplaceApi';
import ReservedDrafts from './ReservedDrafts';
import CheckoutSteps from './CheckoutSteps';
import Shell from './Shell';
import OrderHistory from './OrderHistory';
import CustomerProfile from './CustomerProfile';
import CustomerDashboard from './CustomerDashboard';
import CustomerQuotations from './CustomerQuotations';
import CustomerInstallations from './CustomerInstallations';
import CustomerServiceRequests from './CustomerServiceRequests';
import CustomerWarranties from './CustomerWarranties';
import CustomerWarrantyClaims from './CustomerWarrantyClaims';
import CustomerServiceVisits from './CustomerServiceVisits';
import CustomerOnlineReturns from './CustomerOnlineReturns';
import ProductDetails from './ProductDetails';
import ProductArtwork, { type ProductImagePreview } from './ProductArtwork';
import CategoryNav, { type CategoryChoice } from './CategoryNav';
import RouteOutlet, { useWorkspaceRoute } from './RouteOutlet';
import { marketplaceGuides, marketplaceInfoPages, marketplaceQuotePage, navigationItems, navigateTo, navigateWorkspace, followWorkspaceLink, normalizedPathname, solarPackageDetailId, solarPackagesPath, vendorStorefrontLocation } from './navigation';
import { usePathname } from './RouteOutlet';
import { useSession } from './session';
import BrandFilter from './BrandFilter';
import MarketplaceInfoPage from './MarketplaceInfoPage';
import SolarLanding from './SolarLanding';
import SolarGuide from './SolarGuide';
import MarketplaceVendorActions, { type SolarPackage } from './MarketplaceVendorActions';

type Product = { id: number; sku: string; name: string; price: number; taxRate: number; inStock: boolean; listPrice?: number; discountPercent?: number; categoryId?: number | null; categoryName?: string; image?: ProductImagePreview | null };
type Catalogue = {items:Product[];page:number;size:number;totalElements:number;totalPages:number;catalogueTotal:number;categories:CategoryChoice[];brands?:string[];vendorSlug?:string};
type Line = { productId: number; name: string; quantity: number; unitPrice: number | null; tax: number | null; total: number | null; available: boolean; listPrice?: number | null; discount?: number | null };
type PackageLine = { packageId:number; sku:string; name:string; brand?:string|null; systemType?:string|null; batteryIncluded?:boolean;
  quantity:number; unitPrice:number|null; taxRate:number|null; tax:number|null; total:number|null; available:boolean;
  packageVersion?:number; warrantySummary?:string|null; technicalSpecifications?:string|null; description?:string|null;
  image?:ProductImagePreview|null; components?:{productId:number;sku:string;name:string;quantity:number;componentRole?:string}[];
  priceChanged?:boolean };
type Cart = { id: string | null; vendorSlug: string | null; vendorName: string | null; items: Line[]; packages?:PackageLine[]; total: number; checkoutAvailable: boolean; message: string };
const money = (amount: number | null | undefined) => amount == null ? 'Unavailable' : marketplaceMoney(amount);

function readCategory() {
  const category = new URLSearchParams(window.location.search).get('category');
  return category && (category === 'other' || /^[1-9][0-9]{0,18}$/.test(category)) ? category : 'all';
}

function readProductId() {
  const storefront = vendorStorefrontLocation(window.location.pathname);
  const id = Number(storefront?.id);
  return storefront?.section === 'products' && Number.isSafeInteger(id) ? id : undefined;
}

export default function Marketplace() {
  const { account } = useSession();
  return <MarketplaceContent key={JSON.stringify([account?.actorType, account?.username, account?.membershipId])} canShop={account?.actorType === 'CUSTOMER' && account.permissions.includes('CUSTOMER')} />;
}

function MarketplaceContent({ canShop }: { canShop: boolean }) {
  const path = usePathname();
  const activeRoute = useWorkspaceRoute('online');
  const landing = activeRoute === 'solar-home';
  const storefront = vendorStorefrontLocation(path);
  const [selectedSeller,setSelectedSeller] = useState<{slug:string;name:string}>();
  const [sellerLoading,setSellerLoading] = useState(true);
  const [sellerError,setSellerError] = useState('');
  const slug = selectedSeller?.slug ?? '';
  const storefrontMismatch = Boolean(storefront && selectedSeller && storefront.slug !== selectedSeller.slug);
  useEffect(()=>{
    let active=true;
    marketplaceApi('/api/v1/marketplace/storefront').then((seller:{slug:string;name:string})=>{
      if(!seller||typeof seller.slug!=='string'||!seller.slug)throw new Error('Public seller is not configured');
      if(active){setSelectedSeller({slug:seller.slug,name:seller.name});setSellerError('');}
    }).catch(()=>{if(active)setSellerError('Solar products and packages are temporarily unavailable. Please try again later.');})
      .finally(()=>{if(active)setSellerLoading(false);});
    return()=>{active=false;};
  },[]);
  useEffect(()=>{
    if (sellerLoading || !selectedSeller || storefrontMismatch || window.location.pathname !== path) return;
    if ((landing || activeRoute === 'storefront-products' || activeRoute === 'storefront-packages') && window.location.hash === '#vendor-enquiry') {
      navigateTo(marketplaceQuotePage.path, 'replace');
      return;
    }
    if (activeRoute === 'storefront-packages') {
      const packageId = solarPackageDetailId(path);
      const canonical = solarPackagesPath(slug) + (packageId === undefined ? '' : `/${packageId}`);
      if (path !== canonical) navigateTo(canonical + window.location.search + window.location.hash, 'replace');
      return;
    }
    if (!landing && activeRoute !== 'storefront-products') return;
    if (window.location.hash==='#solar-packages') { navigateTo(solarPackagesPath(slug), 'replace'); return; }
    const canonical=`/vendors/${encodeURIComponent(selectedSeller.slug)}/products`;
    const productSuffix=storefront?.id?`/${storefront.id}`:'';
    const destination=canonical+productSuffix+window.location.search+window.location.hash;
    if(storefront&&path!==canonical+productSuffix)navigateTo(destination);
    else if (!storefront && (normalizedPathname(path) === '/shop' || (landing && (readCategory() !== 'all' || window.location.hash === '#marketplace-product-search')))) {
      navigateTo(destination, 'replace');
    }
  },[sellerLoading,selectedSeller,slug,path,storefront,activeRoute,storefrontMismatch,landing]);
  useEffect(() => {
    if (!slug || activeRoute !== 'storefront-products' || window.location.hash !== '#marketplace-product-search') return;
    document.getElementById('marketplace-product-search')?.focus();
  }, [slug, path, activeRoute]);
  const [products, setProducts] = useState<Product[]>([]);
  const [review, setReview] = useState<Cart>(), [reservedHeld, setReservedHeld] = useState(false), [paid, setPaid] = useState(false);
  const [cart, setCart] = useState<Cart>(), [quantities, setQuantities] = useState<Record<number, number>>({});
  const [pendingProductIds, setPendingProductIds] = useState<Set<number>>(() => new Set());
  const pendingProductIdsRef = useRef<Set<number>>(new Set());
  const [pendingPackageIds,setPendingPackageIds]=useState<Set<number>>(()=>new Set());
  const pendingPackageIdsRef=useRef<Set<number>>(new Set());
  const cartWriteQueue = useRef<Promise<void>>(Promise.resolve());
  const [search, setSearch] = useState(''), [busy, setBusy] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [cartLoading, setCartLoading] = useState(false), [cartActionNotice, setCartActionNotice] = useState(false);
  const [history, setHistory] = useState<Cart[]>(), [restoreTarget, setRestoreTarget] = useState<Cart>();
  const [selectedCategory, setSelectedCategory] = useState(readCategory);
  const [cartEdits,setCartEdits]=useState<Record<number,string>>({});
  const [packageCartEdits,setPackageCartEdits]=useState<Record<number,string>>({});
  const [stockRevision,setStockRevision] = useState(0);
  const [page,setPage]=useState(0),[query,setQuery]=useState(''),[catalogue,setCatalogue]=useState<Catalogue>(),[catalogueLoading,setCatalogueLoading]=useState(true),[catalogueError,setCatalogueError]=useState(''),[loadedKey,setLoadedKey]=useState('');
  useEffect(() => {
    const syncCategory = () => {
      const category = readCategory();
      if (selectedCategory !== category) {
        setSelectedCategory(category);
        setPage(0);
      }
    };
    window.addEventListener('popstate', syncCategory);
    return () => window.removeEventListener('popstate', syncCategory);
  }, [selectedCategory]);
  const searchPending=search.trim()!==query;
  useEffect(()=>{if(search.trim()===query)return;const timer=setTimeout(()=>{setQuery(search.trim());setPage(0);},250);return()=>clearTimeout(timer);},[search,query]);
  const [sort, setSort] = useState('name'), [inStockOnly, setInStockOnly] = useState(false);
  const [brand, setBrand] = useState('');
  useEffect(() => { setBrand(''); }, [slug]);
  const requestKey=JSON.stringify([slug,query,selectedCategory,brand,sort,inStockOnly,page,stockRevision]);
  const catalogueBusy=(catalogueLoading && Boolean(catalogueError))||searchPending||loadedKey!==requestKey;
  const visibleProducts = catalogueBusy?[]:products;
  const [detailId, setDetailId] = useState<number | undefined>(readProductId);
  useEffect(() => { const sync = () => setDetailId(readProductId()); window.addEventListener('popstate', sync); return () => window.removeEventListener('popstate', sync); }, []);
  function openDetails(id: number) { navigateTo(`/vendors/${encodeURIComponent(slug)}/products/${id}`); }
  function closeDetails() { const url = new URL(window.location.href); if (storefront?.section === 'products' && storefront.id) url.pathname = `/vendors/${encodeURIComponent(slug)}/products`; window.history.replaceState({}, '', url); setDetailId(undefined); }
  const storefrontAvailable=Boolean(slug&&catalogue?.vendorSlug===slug&&!catalogueError);
  const packageCartLines=cart?.packages??[];
  const cartSubtotal = (cart?.items.reduce((sum, line) => sum + Number(line.unitPrice ?? 0) * line.quantity, 0) ?? 0)
    + packageCartLines.reduce((sum,line)=>sum+Number(line.unitPrice??0)*line.quantity,0);
  const cartTax = (cart?.items.reduce((sum, line) => sum + Number(line.tax ?? 0), 0) ?? 0)
    + packageCartLines.reduce((sum,line)=>sum+Number(line.tax??0),0);
  const cartSavings = cart?.items.reduce((sum, line) => sum + Number(line.discount ?? 0), 0) ?? 0;
  const cartItemCount=(cart?.items.reduce((sum,line)=>sum+line.quantity,0)??0)
    +packageCartLines.reduce((sum,line)=>sum+line.quantity,0);
  const categories = catalogue?.vendorSlug === slug ? catalogue.categories : undefined;
  const [headerCategories, setHeaderCategories] = useState<{ slug: string; items?: CategoryChoice[]; failed?: boolean }>();
  const menuCategories = headerCategories?.slug === slug ? headerCategories : undefined;
  function loadMenuCategories() {
    if (!slug || categories || menuCategories?.items || (menuCategories && !menuCategories.failed)) return;
    setHeaderCategories({ slug });
    marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/catalogue?size=1`)
      .then((result: Catalogue) => {
        if (result.vendorSlug !== slug || !Array.isArray(result.categories)) throw new Error('Invalid catalogue');
        setHeaderCategories({ slug, items: result.categories });
      }).catch(() => setHeaderCategories({ slug, failed: true }));
  }
  function categoryChanged(category: string) {
    const url = new URL(window.location.href);
    if (category === 'all') url.searchParams.delete('category');
    else url.searchParams.set('category', category);
    navigateTo(url.pathname + url.search + url.hash);
  }
  function clearFilters() {
    categoryChanged('all');
    setSearch('');
    setBrand('');
    setInStockOnly(false);
    setSort('name');
    setPage(0);
  }
  const confirming = !!restoreTarget;
  useEffect(()=>{
    if(!slug||searchPending||storefrontMismatch||activeRoute!=='storefront-products')return;
    let active=true;
    setCatalogueLoading(true);
    const params=new URLSearchParams({q:query,category:selectedCategory,sort,inStock:String(inStockOnly),page:String(page),size:'24'});
    if (brand) params.set('brand', brand);
    marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/catalogue?${params}`).then((value:Catalogue)=>{if(active){setCatalogue(value);setProducts(value.items);setLoadedKey(requestKey);setCatalogueError('');setCatalogueLoading(false);}}).catch(error=>{if(active){setProducts([]);setLoadedKey(requestKey);setCatalogueLoading(false);setCatalogueError(error instanceof MarketplaceError&&error.status===404?'This vendor does not have an online storefront.':'Catalogue unavailable. Check your connection and retry the catalogue.');}});
    return()=>{active=false;};
  },[slug,query,selectedCategory,brand,sort,inStockOnly,page,stockRevision,searchPending,requestKey,storefrontMismatch,activeRoute]);
  function failure(e: unknown) {
    if (e instanceof MarketplaceError && e.status === 403 && /Tenant subscription does not entitle write access to ORDERS/i.test(e.message)) {
      setError('The selected seller is not currently accepting online cart updates. Please request a quote or contact the seller.');
      return;
    }
    setError(e instanceof MarketplaceError && e.status===401
      ? 'Your customer session could not be verified. Refresh your session and try again.'
      : e instanceof MarketplaceError && e.status===403
        ? 'Your customer account is not permitted to perform this cart action. Staff credentials are separate.'
        : 'Request was not confirmed. Refresh the cart before retrying. No payment has been taken.');
  }
  function markProductPending(productId: number, pending: boolean) {
    const next = new Set(pendingProductIdsRef.current);
    if (pending) next.add(productId); else next.delete(productId);
    pendingProductIdsRef.current = next;
    setPendingProductIds(next);
  }
  useEffect(()=>{setCartEdits({});},[cart?.id]);
  const cartQuantity=(line:Line)=>Number(cartEdits[line.productId]??line.quantity);
  const validCartQuantity=(line:Line)=>Number.isInteger(cartQuantity(line))&&cartQuantity(line)>=1&&cartQuantity(line)<=10000;
  async function loadCart() {
    setReview(undefined); setCartLoading(true); setError(''); setNotice(''); setCartActionNotice(false);
    try { setCart(await marketplaceApi('/api/v1/customer/cart')); setCartEdits({}); }
    catch (e) { failure(e); }
    finally { setCartLoading(false); }
  }

  // The customer route is protected by the CUSTOMER actor boundary; load the
  // signed-in customer's own cart when that route becomes active.
  useEffect(() => {
    if (activeRoute !== 'customer-cart' || !canShop) return;
    let active = true;
    setCartLoading(true);
    setError('');
    marketplaceApi('/api/v1/customer/cart')
      .then((current: Cart) => { if (active) { setCart(current); setCartEdits({}); } })
      .catch(e => { if (active) failure(e); })
      .finally(() => { if (active) setCartLoading(false); });
    return () => { active = false; };
  }, [activeRoute, canShop]);

  async function put(product: Pick<Product, 'id' | 'name'>, selectedQuantity?: number): Promise<Cart | undefined> {
    if (!canShop || pendingProductIdsRef.current.has(product.id)) return undefined;
    const target = { productId: product.id, quantity: selectedQuantity ?? quantities[product.id] ?? 1 };
    markProductPending(product.id, true);
    setReview(undefined); setError(''); setNotice(''); setCartActionNotice(false);

    // Keep customer cart writes in order so a slower response cannot replace a newer cart snapshot.
    const previousWrite = cartWriteQueue.current;
    let releaseWrite!: () => void;
    cartWriteQueue.current = new Promise<void>(resolve => { releaseWrite = resolve; });
    await previousWrite.catch(() => undefined);
    try {
      try {
        const updatedCart = await marketplaceApi('/api/v1/customer/cart/items', 'POST', target) as Cart;
        setCart(updatedCart);
        setNotice(`Cart updated: ${target.quantity} × ${product.name}.`);
        setCartActionNotice(true);
        return updatedCart;
      } catch (e) {
        if (e instanceof MarketplaceError && e.status === 409) {
          try { setCart(await marketplaceApi('/api/v1/customer/cart')); }
          catch (loadError) { failure(loadError); }
          setError('The selected online seller or cart changed. Reload the cart and try again.');
        } else failure(e);
        return undefined;
      }
    } finally {
      releaseWrite();
      markProductPending(product.id, false);
    }
  }

  async function buyNow(product: Pick<Product, 'id' | 'name'>, selectedQuantity?: number) {
    const updatedCart = await put(product, selectedQuantity);
    if (updatedCart?.id) navigateWorkspace('online', 'online-checkout');
  }
  function markPackagePending(packageId:number,pending:boolean){
    const next=new Set(pendingPackageIdsRef.current);
    if(pending)next.add(packageId);else next.delete(packageId);
    pendingPackageIdsRef.current=next;setPendingPackageIds(next);
  }
  async function putPackage(item:SolarPackage,selectedQuantity=1):Promise<Cart|undefined>{
    if(!canShop||pendingPackageIdsRef.current.has(item.id)||!Number.isInteger(selectedQuantity)||selectedQuantity<1||selectedQuantity>10000)return undefined;
    const target={packageId:item.id,quantity:selectedQuantity};
    markPackagePending(item.id,true);setReview(undefined);setError('');setNotice('');setCartActionNotice(false);
    const previousWrite=cartWriteQueue.current;
    let releaseWrite!:()=>void;
    cartWriteQueue.current=new Promise<void>(resolve=>{releaseWrite=resolve;});
    await previousWrite.catch(()=>undefined);
    try{
      try{
        const updatedCart=await marketplaceApi('/api/v1/customer/cart/packages','POST',target) as Cart;
        setCart(updatedCart);setNotice(`Cart updated: ${target.quantity} × ${item.name}.`);setCartActionNotice(true);
        return updatedCart;
      }catch(e){
        if(e instanceof MarketplaceError&&e.status===409){
          try{setCart(await marketplaceApi('/api/v1/customer/cart') as Cart);}catch(loadError){failure(loadError);}
          setError('The selected online seller or cart changed. Review the cart and try again.');
        }else failure(e);
        return undefined;
      }
    }finally{releaseWrite();markPackagePending(item.id,false);}
  }
  async function buyNowPackage(item:SolarPackage,selectedQuantity=1){
    const updatedCart=await putPackage(item,selectedQuantity);
    if(updatedCart?.id)navigateWorkspace('online','online-checkout');
  }
  async function updateCartQuantity(productId:number,quantity:number) {
    if(!cart?.vendorSlug||!Number.isInteger(quantity)||quantity<1||quantity>10000)return;
    setReview(undefined); setBusy(true);setError('');setNotice('');
    try{setCart(await marketplaceApi('/api/v1/customer/cart/items','POST',{productId,quantity}));setCartEdits(value=>{const next={...value};delete next[productId];return next;});}
    catch(e){failure(e);}finally{setBusy(false);}
  }
  async function updatePackageCartQuantity(packageId:number,quantity:number){
    if(!cart?.vendorSlug||!Number.isInteger(quantity)||quantity<1||quantity>10000)return;
    setReview(undefined);setBusy(true);setError('');setNotice('');
    try{setCart(await marketplaceApi('/api/v1/customer/cart/packages','POST',{packageId,quantity}) as Cart);
      setPackageCartEdits(value=>{const next={...value};delete next[packageId];return next;});}
    catch(e){failure(e);}finally{setBusy(false);}
  }
  async function removePackage(packageId:number){
    setReview(undefined);setBusy(true);setError('');setNotice('');
    try{setCart(await marketplaceApi(`/api/v1/customer/cart/packages/${packageId}`,'DELETE') as Cart);}
    catch(e){failure(e);}finally{setBusy(false);}
  }
  async function remove(id: number) {
    setReview(undefined); setBusy(true); setError(''); setNotice('');
    try { setCart(await marketplaceApi(`/api/v1/customer/cart/items/${id}`, 'DELETE')); } catch (e) { failure(e); } finally { setBusy(false); }
  }
  async function preview() {
    setReview(undefined); setBusy(true); setError(''); setNotice('');
    try { const quote: Cart = await marketplaceApi('/api/v1/customer/cart/quote', 'POST', {}); setCart(quote); setReview(quote); setCartEdits({}); setNotice(quote.message); }
    catch (e) { if (e instanceof MarketplaceError && e.status === 409) setError('A cart item is unavailable or the cart is empty. Reload it to check stock and prices.'); else failure(e); }
    finally { setBusy(false); }
  }
  async function loadHistory() {
    setReview(undefined); setBusy(true); setError(''); setNotice('');
    try {
      const [current, archived] = await Promise.all([marketplaceApi('/api/v1/customer/cart'), marketplaceApi('/api/v1/customer/cart/history')]);
      setCart(current); setHistory(archived);
    } catch (e) { failure(e); } finally { setBusy(false); }
  }
  async function restore() {
    if (!restoreTarget?.id) return;
    setReview(undefined); setBusy(true); setError(''); setNotice('');
    try {
      setCart(await marketplaceApi('/api/v1/customer/cart/restore', 'POST', { archivedCartId: restoreTarget.id, expectedCartId: cart?.id ?? null }));
      setHistory(undefined); setRestoreTarget(undefined); setNotice('Archived cart restored with current prices. Stock is not reserved.');
    } catch (e) {
      setRestoreTarget(undefined);
      if (e instanceof MarketplaceError && [404,409].includes(e.status)) setError('The cart changed or archived products are unavailable. Reload your cart history before trying again.');
      else failure(e);
    } finally { setBusy(false); }
  }
  const availableIds=navigationItems('online').map(item=>item.id);
  const guide = marketplaceGuides.find(item => item.route === activeRoute);
  const infoPage = marketplaceInfoPages.find(item => item.route === activeRoute);
  const [customerDisplayName, setCustomerDisplayName] = useState<string | null>();
  const cataloguePath = slug ? '/vendors/' + encodeURIComponent(slug) + '/products' : '/shop';
  return <Shell mode="online" availableIds={availableIds} customerDisplayName={customerDisplayName} marketplaceNavigation={{storefrontSlug:slug,categories:categories??menuCategories?.items,categoriesUnavailable:menuCategories?.failed,onBrowseCategories:loadMenuCategories}}>
    {landing && <SolarLanding catalogue={cataloguePath} packages={solarPackagesPath(slug)} />}
    {!landing&&!guide&&!infoPage&&sellerLoading&&<p role="status">Loading solar products and packages…</p>}
    {!landing&&!guide&&!infoPage&&sellerError&&<section className="empty-state" role="alert"><h2>Catalogue unavailable</h2><p>{sellerError}</p></section>}
    {error && <p role="alert">{error}</p>}{notice && <p role="status" className="marketplace-notice">{notice}{cartActionNotice && <> <a href="/customer/cart" onClick={followWorkspaceLink}>View Cart</a></>}</p>}
    {storefrontMismatch || (path.startsWith('/vendors/') && activeRoute==='not-found') ? <section className="empty-state" role="alert"><h2>Storefront not found</h2><p>This storefront is not available.</p></section> : <RouteOutlet id="storefront-products" mode="online"><>
      {slug&&<section className="catalogue-panel" aria-label="Vendor products" aria-busy={catalogueBusy}>
      <div className="market-search"><label>Search products <input id="marketplace-product-search" placeholder="Search panels, inverters, batteries and more" maxLength={120} value={search} onChange={e => setSearch(e.target.value)} /></label></div>
      <div className="retail-catalogue-layout"><details className="marketplace-category-filter">
        <summary>Browse by category{selectedCategory !== 'all' && <span> · {categories?.find(category => category.id === selectedCategory)?.name ?? 'Selected category'}</span>}</summary>
        <CategoryNav categories={categories??[]} selected={selectedCategory} onSelect={categoryChanged} total={catalogue?.catalogueTotal??0}/>
      </details><div className="catalogue-results"><div className="catalogue-toolbar"><BrandFilter brands={catalogue?.vendorSlug===slug?catalogue.brands:undefined} value={brand} onChange={value=>{setBrand(value);setPage(0);}}/><label>Sort products<select value={sort} onChange={event=>{setSort(event.target.value);setPage(0);}}><option value="name">Name A–Z</option><option value="price-low">Price: low to high</option><option value="price-high">Price: high to low</option></select></label><label className="check-label"><input type="checkbox" checked={inStockOnly} onChange={event=>{setInStockOnly(event.target.checked);setPage(0);}}/> In stock only</label><button type="button" className="secondary marketplace-clear-filters" onClick={clearFilters} disabled={selectedCategory==='all'&&!search&&!brand&&!inStockOnly&&sort==='name'}>Clear filters</button><span role="status">{catalogueBusy?'Searching catalogue...':catalogueError?'Results unavailable':`${catalogue?.totalElements??0} products found`}</span></div>
      {catalogueBusy&&<p role="status">Loading products...</p>}{!catalogueBusy&&catalogueError&&<p role="alert">{catalogueError} <button onClick={()=>setStockRevision(value=>value+1)}>Retry catalogue</button></p>}
      {!catalogueBusy&&!catalogueError&&!visibleProducts.length && <div className="empty-state"><h3>No matching products</h3><p>Try another search or change the filters.</p></div>}
      <ul className="product-grid">{visibleProducts.map(product => {
        const quantity = quantities[product.id] ?? 1;
        return <li key={product.id} className="product-card"><ProductArtwork className="product-art" image={product.image} lazy/><h3>{product.name}</h3><p>{product.sku} · {Number(product.listPrice??product.price)>Number(product.price)&&<><del>{marketplaceMoney(product.listPrice??product.price)}</del> </>}{marketplaceMoney(product.price)} + {product.taxRate}% tax · {product.inStock ? 'In stock' : 'Out of stock'}</p>
          {Number(product.discountPercent??0)>0&&<span className="offer-badge">{product.discountPercent}% approved offer</span>}<button type="button" className="secondary" disabled={busy || confirming} onClick={() => openDetails(product.id)}>View details</button>
          {canShop && <><label>Quantity <input type="number" min="1" max="10000" value={quantity} aria-label="Quantity" onChange={e => setQuantities({ ...quantities, [product.id]: Number(e.target.value) })} /></label>
          <div className="product-action-group">
            <button type="button" aria-label="Add to Cart" aria-busy={pendingProductIds.has(product.id)} disabled={busy || confirming || pendingProductIds.has(product.id) || !product.inStock || !Number.isInteger(quantity) || quantity < 1 || quantity > 10000} onClick={() => void put(product)}>Add to Cart</button>
            <button type="button" className="secondary product-buy-now" aria-label="Buy Now" aria-busy={pendingProductIds.has(product.id)} disabled={busy || confirming || pendingProductIds.has(product.id) || !product.inStock || !Number.isInteger(quantity) || quantity < 1 || quantity > 10000} onClick={() => void buyNow(product)}>Buy Now<span className="visually-hidden">{pendingProductIds.has(product.id) ? ' Preparing checkout' : ''}</span></button>
          </div></>}
        </li>;
      })}</ul>{!catalogueBusy&&!catalogueError&&catalogue&&<nav className="catalogue-pagination" aria-label="Catalogue pages"><button className="secondary" disabled={busy||confirming||page===0} onClick={()=>setPage(value=>Math.max(0,value-1))}>Previous products</button><span>Page {page+1} of {Math.max(1,catalogue.totalPages)}</span><button disabled={busy||confirming||page>=catalogue.totalPages-1} onClick={()=>setPage(value=>value+1)}>Next products</button>{page>0&&<button className="secondary" disabled={busy||confirming} onClick={()=>setPage(0)}>First product page</button>}</nav>}</div></div>
    </section>}
      {storefrontAvailable && detailId !== undefined && <ProductDetails
        slug={slug}
        productId={detailId}
        disabled={busy || confirming || pendingProductIds.has(detailId)}
        onClose={closeDetails}
        onAdd={canShop ? (id, quantity) => {
          const product = products.find(item => item.id === id);
          closeDetails();
          setQuantities(value => ({ ...value, [id]: quantity }));
          void put({ id, name: product?.name ?? 'Product' }, quantity);
        } : undefined}
        onBuyNow={canShop ? (id, quantity) => {
          const product = products.find(item => item.id === id);
          closeDetails();
          setQuantities(value => ({ ...value, [id]: quantity }));
          void buyNow({ id, name: product?.name ?? 'Product' }, quantity);
        } : undefined}
      />}
    </></RouteOutlet>}
    {infoPage && <MarketplaceInfoPage page={infoPage} seller={selectedSeller} sellerLoading={sellerLoading}/>}
    {guide && <SolarGuide key={guide.route} guide={guide} catalogue={cataloguePath} enquiry={slug ? marketplaceQuotePage.path : undefined}/>}
    <RouteOutlet id="storefront-packages" mode="online">
      {selectedSeller && !storefrontMismatch && <MarketplaceVendorActions key={slug} slug={slug} vendorName={selectedSeller.name} canShop={canShop}
        disabled={busy||confirming} pendingPackageIds={pendingPackageIds}
        onAdd={(item,quantity)=>void putPackage(item,quantity)}
        onBuyNow={(item,quantity)=>void buyNowPackage(item,quantity)}/>} 
    </RouteOutlet>
    <RouteOutlet id="customer-cart" mode="online"><>
      <CheckoutSteps cartItems={cartItemCount} reviewing={!!review&&review===cart} reserved={reservedHeld} paid={paid}/>
      <section className="customer-cart" aria-label="Customer cart" aria-busy={cartLoading || busy}>
        <header className="customer-cart-heading">
          <div><span className="eyebrow">Your selection</span><h2>Cart</h2><p>{cart?.vendorName ? `Sold by ${cart.vendorName}` : 'Review your selected products'}{cartItemCount>0&&` · ${cartItemCount} ${cartItemCount===1?'item':'items'}`}</p></div>
          <button type="button" className="secondary cart-refresh" disabled={cartLoading || busy || confirming} onClick={loadCart}>Refresh cart</button>
        </header>
        {(cartLoading || (!cart && !error)) && <p role="status">Loading your cart…</p>}
        {!cartLoading && !cart && error && <div className="empty-state"><h3>Your cart could not be loaded</h3><p>Retry the cart request to see your latest items.</p><button type="button" className="secondary" disabled={busy} onClick={loadCart}>Retry</button></div>}
        {!cartLoading && cart && cart.items.length === 0 && packageCartLines.length===0 && <div className="empty-state customer-cart-empty"><h3>Your cart is empty</h3><p>Browse the online store and add products when you are ready.</p><a className="customer-cart-continue" href={cataloguePath} onClick={followWorkspaceLink}>Continue shopping</a></div>}
        {!cartLoading && cart && (cart.items.length > 0||packageCartLines.length>0) && <div className="customer-cart-layout">
          <ul className="customer-cart-items" aria-label="Cart items">
            {cart.items.map(line => <li className="customer-cart-item" key={line.productId}>
              <div className="cart-item-description">
                <h3>{line.name}</h3>
                <p>{cart.vendorName ? `Sold by ${cart.vendorName}` : 'Online store'}{!line.available && ' · Unavailable for checkout'}</p>
                {Number(line.discount??0)>0 && <span className="saving-label">You save {money(line.discount??null)}</span>}
              </div>
              <div className="cart-item-unit">
                <span>Unit price</span><strong>{money(line.unitPrice)}</strong>
                <small>Tax {money(line.tax)}</small>
              </div>
              <div className="cart-quantity-editor">
                <button type="button" disabled={busy || confirming || line.unitPrice===null || !validCartQuantity(line) || cartQuantity(line)<=1} aria-label="Decrease quantity" onClick={()=>updateCartQuantity(line.productId,cartQuantity(line)-1)}>−</button>
                <label>Quantity<input aria-label="Quantity" type="number" min="1" max="10000" disabled={busy || confirming || line.unitPrice===null} value={cartEdits[line.productId]??String(line.quantity)} onChange={event=>setCartEdits(value=>({...value,[line.productId]:event.target.value}))}/></label>
                <button type="button" disabled={busy || confirming || line.unitPrice===null || !validCartQuantity(line) || cartQuantity(line)>=10000} aria-label="Increase quantity" onClick={()=>updateCartQuantity(line.productId,cartQuantity(line)+1)}>+</button>
                <button type="button" className="secondary" aria-label="Update quantity" disabled={busy || confirming || line.unitPrice===null || !Number.isInteger(Number(cartEdits[line.productId]??line.quantity)) || Number(cartEdits[line.productId]??line.quantity)<1 || Number(cartEdits[line.productId]??line.quantity)>10000} onClick={()=>updateCartQuantity(line.productId,Number(cartEdits[line.productId]??line.quantity))}>Update quantity</button>
              </div>
              <div className="cart-item-total">
                <span>Line total</span><strong>{money(line.total)}</strong>
                <button type="button" className="cart-remove" aria-label="Remove item" disabled={busy || confirming} onClick={() => remove(line.productId)}>Remove</button>
              </div>
            </li>)}
            {packageCartLines.map(line=><li className="customer-cart-item solar-package-cart-item" key={`package-${line.packageId}`}>
              <div className="cart-item-description">
                <span className="eyebrow">Solar Package · {line.systemType??'System'}</span>
                <h3>{line.name}</h3>
                <p>{cart.vendorName? `Sold by ${cart.vendorName}`:'Online store'}{!line.available&&' · Unavailable for checkout'}</p>
                {line.priceChanged&&<p role="alert">Package details or price changed. Remove and add the current package before checkout.</p>}
              </div>
              <div className="cart-item-unit"><span>Unit price</span><strong>{money(line.unitPrice)}</strong><small>Tax {money(line.tax)}</small></div>
              <div className="cart-quantity-editor">
                <button type="button" disabled={busy||confirming||line.unitPrice===null||line.quantity<=1} aria-label="Decrease package quantity" onClick={()=>updatePackageCartQuantity(line.packageId,line.quantity-1)}>−</button>
                <label>Quantity<input aria-label="Package quantity" type="number" min="1" max="10000" disabled={busy||confirming||line.unitPrice===null} value={packageCartEdits[line.packageId]??String(line.quantity)} onChange={event=>setPackageCartEdits(value=>({...value,[line.packageId]:event.target.value}))}/></label>
                <button type="button" disabled={busy||confirming||line.unitPrice===null||line.quantity>=10000} aria-label="Increase package quantity" onClick={()=>updatePackageCartQuantity(line.packageId,line.quantity+1)}>+</button>
                <button type="button" className="secondary" disabled={busy||confirming||line.unitPrice===null||!Number.isInteger(Number(packageCartEdits[line.packageId]??line.quantity))||Number(packageCartEdits[line.packageId]??line.quantity)<1||Number(packageCartEdits[line.packageId]??line.quantity)>10000} onClick={()=>updatePackageCartQuantity(line.packageId,Number(packageCartEdits[line.packageId]??line.quantity))}>Update quantity</button>
              </div>
              <div className="cart-item-total"><span>Line total</span><strong>{money(line.total)}</strong>
                <button type="button" className="cart-remove" disabled={busy||confirming} aria-label="Remove solar package" onClick={()=>removePackage(line.packageId)}>Remove</button>
              </div>
            </li>)}
          </ul>
          <aside className="customer-cart-summary" aria-label="Order summary">
            <h3>Order summary</h3>
            <dl>
              <div><dt>Items before tax</dt><dd>{money(cartSubtotal)}</dd></div>
              {cartSavings > 0 && <div className="cart-savings"><dt>Promotion savings</dt><dd>−{money(cartSavings)}</dd></div>}
              <div><dt>Tax</dt><dd>{money(cartTax)}</dd></div>
              <div className="cart-estimated-total"><dt>Estimated total</dt><dd>{money(cart.total)}</dd></div>
            </dl>
            <p>Prices and stock are rechecked at checkout. Cart items do not reserve stock.</p>
            <button type="button" disabled={busy || cartLoading || confirming || (!cart.items.length&&!packageCartLines.length)
              ||cart.items.some(line=>!line.available)||packageCartLines.some(line=>!line.available||line.priceChanged)} onClick={preview}>Preview checkout</button>
            <a className="checkout-link" href="/customer/reserved-cart" onClick={event=>{event.preventDefault();navigateWorkspace('online','online-checkout');}}>Continue to checkout →</a>
            {cart.message && <p className="cart-message">{cart.message}</p>}
            {review===cart&&Object.keys(cartEdits).length===0&&<section aria-label="Checkout review" className="checkout-review">
              <h3>Review your solar order</h3><p>Seller: {review.vendorName} · One vendor, one order</p>
              <ul>{review.items.map(line=><li key={`product-${line.productId}`}>{line.name} × {line.quantity} · {money(line.total)}{!line.available&&' · Unavailable'}</li>)}
                {(review.packages??[]).map(line=><li key={`package-${line.packageId}`}>Solar Package: {line.name} × {line.quantity} · {money(line.total)}{!line.available&&' · Unavailable'}{line.priceChanged&&' · Changed'}</li>)}</ul>
              <dl>
                <dt>Items before tax</dt><dd>{money(review.items.reduce((sum,line)=>sum+Number(line.unitPrice??0)*line.quantity,0)+(review.packages??[]).reduce((sum,line)=>sum+Number(line.unitPrice??0)*line.quantity,0))}</dd>
                <dt>Promotion savings included</dt><dd>{money(review.items.reduce((sum,line)=>sum+Number(line.discount??0),0))}</dd>
                <dt>Tax</dt><dd>{money(review.items.reduce((sum,line)=>sum+Number(line.tax??0),0)+(review.packages??[]).reduce((sum,line)=>sum+Number(line.tax??0),0))}</dd>
                <dt>Server total</dt><dd>{money(review.total)}</dd>
              </dl>
              <p>No payment has been taken. This quote does not reserve stock. Choose payment options after reserving. Test payments require explicit pre-production configuration; a reservation is an unpaid draft.</p>
            </section>}
          </aside>
        </div>}
      </section>
    </></RouteOutlet>
    <RouteOutlet id="online-checkout" mode="online"><>
      <CheckoutSteps cartItems={cart?.items.length??0} reviewing={!!review&&review===cart} reserved={reservedHeld} paid={paid}/>
      <ReservedDrafts mode="online" onBlocked={setReservedHeld} onPaymentComplete={()=>{setPaid(true);setReview(undefined);setNotice("Test payment completed. No funds were collected. View the saved order in order history.");void marketplaceApi("/api/v1/customer/cart").then(value=>{setCart(value);setCartEdits({});}).catch(()=>setNotice("Check order history and reload your cart before another payment."));}} cartId={cart?.id} disabled={busy||confirming} onStockChange={()=>setStockRevision(value=>value+1)}/>
    </></RouteOutlet>
    <RouteOutlet id="saved-vendor-carts" mode="online"><section aria-label="Archived carts"><h2>Saved vendor carts</h2>
      <button disabled={busy || confirming} onClick={loadHistory}>Load archived carts</button>
      {history && (history.length ? <ul>{history.map(saved => <li key={saved.id}><h3>{saved.vendorName}</h3>
        <p>{[...saved.items.map(line => `${line.name} × ${line.quantity}`),...(saved.packages??[]).map(line => `Solar Package: ${line.name} × ${line.quantity}`)].join(', ')} · Current estimate {money(saved.total)}</p>
        <button disabled={busy || confirming || (!saved.items.length&&!(saved.packages??[]).length)} onClick={() => setRestoreTarget(saved)}>Restore {saved.vendorName} cart</button>
      </li>)}</ul> : <p>No archived carts found.</p>)}
    </section></RouteOutlet>
    <RouteOutlet id="customer-dashboard" mode="online"><CustomerDashboard/></RouteOutlet>
    <RouteOutlet id="customer-quotations" mode="online"><CustomerQuotations/></RouteOutlet>
    <RouteOutlet id="customer-installations" mode="online"><CustomerInstallations/></RouteOutlet>
    <RouteOutlet id="customer-service-requests" mode="online"><CustomerServiceRequests/></RouteOutlet>
    <RouteOutlet id="customer-warranties" mode="online"><CustomerWarranties/></RouteOutlet>
    <RouteOutlet id="customer-warranty-claims" mode="online"><CustomerWarrantyClaims/></RouteOutlet>
    <RouteOutlet id="customer-service-visits" mode="online"><CustomerServiceVisits/></RouteOutlet>
    <RouteOutlet id="customer-online-returns" mode="online"><CustomerOnlineReturns/></RouteOutlet>
    <RouteOutlet id="customer-purchases" mode="online"><OrderHistory mode="online"/></RouteOutlet>
    <RouteOutlet id="customer-profile" mode="online"><CustomerProfile onDisplayNameSaved={setCustomerDisplayName}/></RouteOutlet>
    {restoreTarget && <RouteOutlet id="saved-vendor-carts" mode="online"><section role="dialog" aria-modal="true" aria-labelledby="restore-title"><h2 id="restore-title">Restore archived vendor cart?</h2>
      <p>Restore your saved {restoreTarget.vendorName} cart using current prices. Your active cart will be archived with its items retained. This does not reserve stock or place an order.</p>
      <button disabled={busy} onClick={() => setRestoreTarget(undefined)}>Keep active cart</button><button disabled={busy} onClick={restore}>Confirm cart restore</button>
    </section></RouteOutlet>}
  </Shell>;
}
