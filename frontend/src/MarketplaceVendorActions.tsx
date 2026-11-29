import { marketplaceMoney } from './marketplaceMoney';
import { useEffect, useState } from 'react';
import { marketplaceApi } from './marketplaceApi';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';

type SolarPackage = {
  id: number;
  name: string;
  description?: string;
  systemCapacityKw?: number;
  packagePrice?: number;
};

export default function MarketplaceVendorActions({ slug, showPackages = false }: { slug: string; showPackages?: boolean }) {
  const [section, setSection] = useState(window.location.hash);
  const [packages, setPackages] = useState<SolarPackage[]>();
  const [error, setError] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    const sync = () => setSection(window.location.hash);
    window.addEventListener('hashchange', sync);
    window.addEventListener('popstate', sync);
    return () => {
      window.removeEventListener('hashchange', sync);
      window.removeEventListener('popstate', sync);
    };
  }, []);
  useEffect(() => {
    if (!showPackages) return;
    let active = true;
    setError(false);
    setPackages(undefined);
    marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/packages`).then(value => {
      if (!Array.isArray(value)) throw new Error('Invalid package list');
      if (active) setPackages(value);
    }).catch(() => { if (active) setError(true); });
    return () => { active = false; };
  }, [slug, showPackages, retry]);
  return <>
    {showPackages && <div id="solar-packages" tabIndex={-1}>
      <section aria-label="Solar packages">
        <h1>Solar packages</h1>
        {error ? <p role="alert">Solar packages could not be loaded. <button onClick={() => setRetry(value => value + 1)}>Retry</button></p>
          : !packages ? <p role="status">Loading solar packages…</p>
          : packages.length === 0 ? <p>This vendor has no published solar packages.</p>
          : <ul>{packages.map(item => <li key={item.id}>
            <h2>{item.name}</h2>
            {item.systemCapacityKw != null && <p>{item.systemCapacityKw} kW</p>}
            {item.description && <p>{item.description}</p>}
            {item.packagePrice != null && <p>Package price: {marketplaceMoney(item.packagePrice)}</p>}
            <a href="#vendor-enquiry">Ask this vendor about {item.name}</a>
          </li>)}</ul>}
      </section>
    </div>}
    <div id="vendor-enquiry" tabIndex={-1}>
      {section === '#vendor-enquiry' && <MarketplaceEnquiryForm slug={slug} />}
    </div>
  </>;
}
