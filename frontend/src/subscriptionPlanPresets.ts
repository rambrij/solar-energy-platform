const entryFeatures = ['POS', 'CATALOG'];
const basicFeatures = [...entryFeatures, 'INVENTORY', 'ADMINISTRATION', 'LEADS', 'QUOTATIONS', 'ORDERS', 'REPORTING'];
const fullFeatures = [...basicFeatures, 'CRM', 'RETURNS', 'FINANCE', 'SHIPMENTS', 'SERVICE'];

const intervals = ['MONTHLY', 'QUARTERLY', 'YEARLY'] as const;
const presets = [
  { name: 'Trial', prices: [0], users: 1, storage: 512, branches: 1, warehouses: 0, features: entryFeatures },
  { name: 'Basic', prices: [999, 2847, 10190], users: 2, storage: 1024, branches: 1, warehouses: 0, features: basicFeatures },
  { name: 'Premium', prices: [2999, 8367, 28790], users: 6, storage: 10240, branches: 3, warehouses: 2, features: fullFeatures },
  { name: 'Enterprise', prices: [9999, 26997, 89991], users: 50, storage: 51200, branches: 10, warehouses: 10, features: fullFeatures },
];

export const defaultSubscriptionPlans = presets.flatMap(preset => preset.prices.map((price, index) => {
  const billingInterval = intervals[index];
  const trial = preset.name === 'Trial';
  const displayName = trial ? 'Trial' : `${preset.name} · ${billingInterval[0]}${billingInterval.slice(1).toLowerCase()}`;
  return {
    planKey: trial ? 'trial' : `${preset.name.toLowerCase()}-${billingInterval.toLowerCase()}`,
    displayName,
    price,
    currency: 'INR',
    billingInterval,
    maxUsers: preset.users,
    maxStorageMb: preset.storage,
    maxBranches: preset.branches,
    maxWarehouses: preset.warehouses,
    entitlements: JSON.stringify({ features: Object.fromEntries(preset.features.map(key => [key, true])) }),
    trialEligible: trial,
    graceDays: trial ? 0 : 7,
    taxMetadata: '{}',
    invoiceDescription: `${displayName} SaaS subscription`,
  };
}));
