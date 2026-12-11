import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume } from './pos-fixtures';

const reason = 'POS-005 catalog and bill acceptance';

test('POS-005 searches, scans and edits a bill with receipt-matching tax and change', async ({ page }) => {
  test.setTimeout(90_000);
  const admin = await signIn(page, demo.vendorAdmin.username, demo.vendorAdmin.password);
  const suffix = randomUUID().slice(0, 8);
  const barcode = 'POS005-BAR-' + suffix;
  const first = await createStockedProduct(page, admin, 'POS005-TAX-' + suffix, 3.75, reason, { barcode, taxRate: 9.2 });
  const second = await createStockedProduct(page, admin, 'POS005-DISC-' + suffix, 10, reason);
  const employees = await apiAs(page, admin, '/api/v1/vendor/employees');
  expect(employees.status).toBe(200);
  const registerId = employees.body.find((row: { username: string }) =>
    row.username === demo.vendorAdmin.username)?.registerIds[0];
  expect(registerId).toBeTruthy();
  await openOrResume(page, admin, registerId);
  await page.goto('/vendor/pos');
  await page.getByRole('button', { name: 'Resume register ' + registerId, exact: true }).click();

  const search = page.getByRole('textbox', { name: 'Search name, SKU or scan barcode' });
  const added = (name: string) => page.getByText('Added ' + name, { exact: true });
  await search.fill(first.name.toLowerCase());
  await page.getByRole('button', { name: 'Add ' + first.name, exact: true }).click();
  await expect(added(first.name)).toBeVisible();

  await search.fill(barcode.slice(0, -1));
  await search.press('Enter');
  await expect(page.getByText(/No exact SKU or barcode match/)).toBeVisible();
  await expect(search).toBeFocused();

  await search.fill(barcode.toLowerCase());
  await search.press('Enter');
  await expect(added(first.name)).toBeVisible();
  await expect(search).toHaveValue('');
  await expect(search).toBeFocused();

  await search.fill(second.sku.slice(0, -1).toLowerCase());
  await expect(page.getByRole('button', { name: 'Add ' + second.name, exact: true })).toBeVisible();
  await search.fill(second.sku);
  await search.press('Enter');
  await expect(added(second.name)).toBeVisible();

  await page.getByRole('link', { name: 'Current Bill' }).click();
  const quantity = (id: number) => page.getByRole('spinbutton', { name: 'Quantity ' + id, exact: true });
  await expect(quantity(first.id)).toHaveValue('2');
  await page.getByRole('button', { name: 'Decrease ' + first.name }).click();
  await expect(quantity(first.id)).toHaveValue('1');
  await quantity(second.id).fill('3');
  await expect(quantity(second.id)).toHaveValue('3');
  await page.getByRole('button', { name: 'Remove ' + second.name }).click();
  await expect(quantity(second.id)).toHaveCount(0);

  const summary = page.locator('.bill-summary');
  const amount = (label: string) => summary.locator('div').filter({ has: page.getByText(label, { exact: true }) }).locator('dd');
  await expect(amount('Subtotal before discounts')).toHaveText('3.75');
  await expect(amount('Tax')).toHaveText('0.35');
  await expect(amount('Amount due (estimate)')).toHaveText('4.10');

  await page.getByRole('link', { name: 'Cashier Session' }).click();
  await search.fill(second.sku);
  await search.press('Enter');
  await expect(added(second.name)).toBeVisible();
  await page.getByRole('link', { name: 'Current Bill' }).click();
  await expect(quantity(second.id)).toHaveValue('1');
  await page.getByLabel('Line discount % ' + second.name).fill('5');
  await page.getByLabel('Discount reason').fill(reason);
  await expect(amount('Subtotal before discounts')).toHaveText('13.75');
  await expect(amount('Total discounts')).toHaveText('−0.50');
  await expect(amount('Tax')).toHaveText('0.35');
  await expect(amount('Amount due (estimate)')).toHaveText('13.60');

  const cash = page.getByLabel('Cash received', { exact: true });
  const complete = page.getByRole('button', { name: 'Complete cash sale' });
  await cash.fill('13.59');
  await expect(page.getByText('Cash still due: 0.01')).toBeVisible();
  await expect(complete).toBeDisabled();
  await cash.fill('20');
  await expect(page.getByText(/Estimated change: 6\.40/)).toBeVisible();
  const sold = page.waitForResponse(response => response.url().endsWith('/api/v1/vendor/pos/sales')
    && response.request().method() === 'POST');
  await complete.click();
  const response = await sold;
  expect(response.status(), await response.text()).toBe(200);
  const sale = await response.json();
  expect(sale).toMatchObject({ total: 13.60, cash_received: 20, change_given: 6.40 });
  expect(sale.items).toEqual(expect.arrayContaining([
    expect.objectContaining({ name: first.name, quantity: 1, discount: 0, tax: 0.35, total: 4.10 }),
    expect.objectContaining({ name: second.name, quantity: 1, discount: 0.50, tax: 0, total: 9.50 }),
  ]));
  const receipt = page.getByRole('region', { name: 'Sale receipt' });
  await expect(receipt.getByText('13.60', { exact: true })).toBeVisible();
  await expect(receipt.getByText('6.40', { exact: true })).toBeVisible();
});
