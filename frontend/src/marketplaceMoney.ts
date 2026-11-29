const rupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });

export function marketplaceMoney(amount: number | string) {
  return rupees.format(Number(amount));
}
