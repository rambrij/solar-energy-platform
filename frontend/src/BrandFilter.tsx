type Props = {
  brands?: string[];
  value: string;
  onChange: (value: string) => void;
  disabled?: boolean;
};

export default function BrandFilter({ brands = [], value, onChange, disabled }: Props) {
  return <label>Filter by brand<select value={value} onChange={event => onChange(event.target.value)} disabled={disabled}>
    <option value="">All brands</option>
    {value && !brands.includes(value) && <option value={value}>{value}</option>}
    {brands.map(brand => <option key={brand} value={brand}>{brand}</option>)}
  </select></label>;
}
