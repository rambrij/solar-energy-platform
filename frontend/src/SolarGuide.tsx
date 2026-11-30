import { useEffect } from 'react';
import { followWorkspaceLink, marketplaceGuides } from './navigation';

const technologySource = 'https://www.energy.gov/cmei/systems/solar-photovoltaic-cell-basics';
const designSource = 'https://www.energy.gov/cmei/systems/solar-photovoltaic-system-design-basics';
const cellDesignSource = 'https://www.nrel.gov/docs/fy24osti/86496.pdf';
const efficiencySource = 'https://www.energy.gov/cmei/systems/solar-photovoltaic-performance-and-efficiency-basics';

const guides = {
  'solar-technology': {
    intro: 'Compare solar panel technologies and learn what to check before choosing modules for your roof or site.',
    comparison: 'Compare panel technologies',
    options: [
      { name: 'Monocrystalline silicon', text: 'These cells use single-crystal silicon. Compare module efficiency and dimensions when usable roof space is limited.' },
      { name: 'Polycrystalline silicon', text: 'These cells use silicon made up of multiple crystals. When comparing an existing or available offer, check the actual module rating, footprint, and warranty.' },
      { name: 'Thin-film modules', text: 'A light-absorbing layer is deposited on a substrate such as glass or metal. Weight and flexibility depend on the particular module design.' },
      { name: 'Mono PERC', text: 'PERC treats the rear surface of a silicon cell to reduce electrical losses. Mono PERC combines that cell design with a monocrystalline wafer.' },
      { name: 'TOPCon', text: 'A very thin oxide layer is part of the electrical contact. This design reduces losses at the contact and can improve cell efficiency.' },
      { name: 'Heterojunction (HJT)', text: 'Thin layers of amorphous silicon are applied to a crystalline silicon wafer. Compare the finished module’s efficiency, warranty and temperature performance.' },
      { name: 'Bifacial modules', text: 'These collect light from the front and rear. Rear-side output depends on the surface below, the clearance behind the panel, and shading from the mounting structure.' },
    ],
    checklist: 'What to compare on a quote',
    checks: [
      'Rated watts and module dimensions. Compare the total system size that fits the usable area.',
      'Module efficiency and temperature coefficient. Ask how local heat and shade affect estimated generation.',
      'Module and inverter compatibility, warranty terms, and the assumptions behind any annual energy estimate.',
    ],
    sources: [{ label: 'U.S. Department of Energy — photovoltaic cell basics', url: technologySource },
      { label: 'Research roadmap — PERC, TOPCon and silicon heterojunction cell designs', url: cellDesignSource },
      { label: 'U.S. Department of Energy — photovoltaic performance and efficiency', url: efficiencySource }],
  },
  'mounting-structures': {
    intro: 'Compare rooftop and ground mounting options, and learn what an installer needs to check during a site survey.',
    comparison: 'Compare mounting options',
    options: [
      { name: 'Pitched-roof rails', text: 'The array typically follows the roof slope. The installer checks the roof covering, structural attachment points, and waterproofing details.' },
      { name: 'Flat-roof tilted racks', text: 'Tilted rows can use engineered anchors or ballast where suitable. Verify roof capacity, wind uplift, drainage, and spacing to limit row-to-row shade.' },
      { name: 'Metal shed roofs', text: 'Roof profile and seam type determine the mounting options. The installer should verify compatibility with the roof system, load transfer, and weather sealing.' },
      { name: 'Elevated rooftop structures', text: 'Raised frames can preserve usable space below the array. Extra height affects wind loading, so have an engineer verify the frame, anchorage, and access.' },
      { name: 'Ground-mounted arrays', text: 'Where land is available, a ground mount offers more flexibility in orientation and layout. The site design depends on soil, drainage, foundations, and available clearance. A fixed rack holds one orientation, while a tracker moves the modules during the day.' },
    ],
    checklist: 'What to discuss during a site survey',
    checks: [
      'Share roof or site photos, roof age and material, and any known repairs or shaded areas.',
      'Ask the installer to confirm structural capacity, wind exposure, waterproofing, and corrosion protection. Check that the proposed steel or aluminium components, fasteners and finishes suit the site.',
      'Review the proposed layout for access, drainage, cable routing, and space for cleaning and maintenance.',
    ],
    sources: [{ label: 'U.S. Department of Energy — photovoltaic system design and mounting', url: designSource }],
  },
};

export default function SolarGuide({ guide, catalogue, enquiry }: {
  guide: typeof marketplaceGuides[number];
  catalogue: string;
  enquiry?: string;
}) {
  const content = guides[guide.route];
  const related = marketplaceGuides.find(item => item.route !== guide.route);
  useEffect(() => {
    const previous = document.title;
    document.title = guide.label + ' | Saumya Solar';
    return () => { document.title = previous; };
  }, [guide.label]);

  return <article className="solar-guide">
    <header className="solar-guide-hero">
      <h1>{guide.label}</h1>
      <p>{content.intro}</p>
    </header>
    <section aria-labelledby="guide-comparison">
      <h2 id="guide-comparison">{content.comparison}</h2>
      <ul className="solar-guide-options">
        {content.options.map(option => <li key={option.name}><h3>{option.name}</h3><p>{option.text}</p></li>)}
      </ul>
    </section>
    <section className="solar-guide-checklist">
      <h2>{content.checklist}</h2>
      <ul>{content.checks.map(check => <li key={check}>{check}</li>)}</ul>
    </section>
    <div className="solar-guide-actions">
      <a href={catalogue} onClick={followWorkspaceLink}>Browse products</a>
      {enquiry && <a href={enquiry} onClick={followWorkspaceLink}>Request a quote or survey</a>}
      {related && <a href={related.path} onClick={followWorkspaceLink}>{related.label}</a>}
    </div>
    <footer className="solar-guide-sources">
      <h2>Further reading</h2>
      <ul>{content.sources.map(source => <li key={source.url}><a href={source.url}>{source.label}</a></li>)}</ul>
    </footer>
  </article>;
}
