import { randomUUID } from 'node:crypto';
import { expect, type Page } from '@playwright/test';
import { apiAs } from './helpers';

const posFixturePath = '/api/v1/vendor/pos';
type Product = { id: number; sku: string; name: string; version: number };

export async function openOrResume(page: Page, token: string, registerId: number): Promise<string> {
  const active = await apiAs(page, token, posFixturePath + '/sessions/active');
  expect(active.status).toBe(200);
  const session = active.body.find((row: { registerId: number; state: string }) =>
    row.registerId === registerId && row.state === 'OPEN');
  if (session) return session.id;

  const opened = await apiAs(page, token, posFixturePath + '/sessions', 'POST', { registerId, openingFloat: 0 });
  expect(opened.status, JSON.stringify(opened.body)).toBe(200);
  return opened.body.id;
}

export async function openWorkspaceLink(page: Page, label: string): Promise<void> {
  const navigation = page.getByRole('navigation', { name: 'Workspace sections' });
  if (!(await navigation.isVisible().catch(() => false))) {
    const toggle = page.getByRole('button', { name: 'Open workspace menu' });
    if (await toggle.isVisible().catch(() => false)) await toggle.click();
  }
  await expect(navigation).toBeVisible();
  // Query the DOM link rather than the accessibility tree first: links inside
  // a collapsed navigation group are intentionally hidden and omitted from
  // getByRole until their parent group is expanded.
  const link = navigation.locator('a').filter({ hasText: label }).first();
  if (!(await link.isVisible().catch(() => false))) {
    const group = link.locator(
      'xpath=ancestor::div[contains(concat(" ", normalize-space(@class), " "), " workspace-menu-group ")]'
    ).first();
    const toggle = group.locator('button.workspace-menu-group-toggle');
    await expect(toggle).toBeVisible();
    if (await toggle.getAttribute('aria-expanded') !== 'true') await toggle.click();
  }
  await expect(link).toBeVisible();
  await link.click();
}

export async function createStockedProduct(page: Page, token: string, sku: string, price: number, reason: string, options: { barcode?: string; taxRate?: number; description?: string } = {}): Promise<Product> {
  const created = await apiAs(page, token, '/api/v1/vendor/products', 'POST', {
    sku,
    name: 'Browser fixture ' + sku,
    price, taxRate: options.taxRate ?? 0, barcode: options.barcode, description: options.description, published: true, expectedVersion: 0, reason,
  });
  expect(created.status, JSON.stringify(created.body)).toBe(200);
  const product = created.body as Product;
  expect(product.id).toBeGreaterThan(0);
  const receipt = await apiAs(page, token, '/api/v1/vendor/inventory/receipts', 'POST', {
    productId: product.id, quantity: 4, reason,
  }, randomUUID());
  expect(receipt.status, JSON.stringify(receipt.body)).toBe(200);
  return product;
}
