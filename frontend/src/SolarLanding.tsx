import { followWorkspaceLink, marketplaceGuides, marketplaceQuotePage } from './navigation';

export default function SolarLanding({ catalogue, packages }: { catalogue: string; packages?: string }) {
  const solarResources = [
    {
      title: 'Solar packages',
      description: 'Compare systems with components designed to work together, from grid-connected setups to options with battery backup.',
      links: [{ label: 'Explore solar packages', path: packages }],
    },
    {
      title: 'Panels, inverters and batteries',
      description: 'Find the equipment you need to build a new solar system or upgrade the one you already have.',
      links: [{ label: 'Browse solar products', path: catalogue }],
    },
    {
      title: 'Solar technology',
      description: 'Learn how panels, inverters and storage work together and what to consider before you choose a system.',
      links: [
        { label: 'Read the Technology Guide', path: marketplaceGuides[0].path },
        { label: 'Mounting Structures', path: marketplaceGuides[1].path },
      ],
    },
  ];
  return <div className="solar-landing">
    <section className="solar-landing-hero" aria-labelledby="solar-home-title">
      <div className="solar-landing-intro">
        <p className="solar-landing-kicker">Solar for homes and businesses</p>
        <h1 id="solar-home-title">Make more of <em>every sunrise.</em></h1>
        <p>Turn your roof into a source of cleaner power. Explore solar equipment and complete systems, or request a site survey to find the right fit for your property.</p>
        <div className="solar-landing-actions">
          <a className="solar-landing-primary" href={marketplaceQuotePage.path} onClick={followWorkspaceLink}>{marketplaceQuotePage.label}</a>
          <a className="solar-landing-secondary" href={catalogue} onClick={followWorkspaceLink}>Explore products <span aria-hidden="true">↗</span></a>
        </div>
      </div>
      <img src="/solar-rooftop.jpg" alt="Solar panels installed on a rooftop" fetchPriority="high" />
    </section>
    <section className="solar-landing-resources" aria-labelledby="solar-resource-title">
      <div className="solar-landing-section-heading">
        <h2 id="solar-resource-title">Find the right way to go solar</h2>
        <p>Compare equipment, explore complete systems and get to know the technology before you decide.</p>
      </div>
      <div className="solar-landing-grid">
        {solarResources.map(resource => <article key={resource.title}>
          <h3>{resource.title}</h3>
          <p>{resource.description}</p>
          <div className="solar-landing-resource-links">
            {resource.links.filter(link => link.path).map(link =>
              <a key={link.path} href={link.path} onClick={followWorkspaceLink}>
                {link.label} <span aria-hidden="true">↗</span>
              </a>
            )}
          </div>
        </article>)}
      </div>
    </section>
  </div>;
}
