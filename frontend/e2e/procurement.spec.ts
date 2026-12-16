import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { demo, signIn } from './helpers';
import { openWorkspaceLink } from './pos-fixtures';

test('supplier-to-purchase-order journey uses maker-checker and the existing stock receiving flow', async ({ browser }) => {
  test.setTimeout(180_000);
  const suffix = randomUUID().slice(0, 8).toUpperCase();
  const supplierName = 'Browser Supplier ' + suffix;
  const supplierSku = 'SUP-' + suffix;
  const adminContext = await browser.newContext();
  const operationsContext = await browser.newContext();
  const inventoryContext = await browser.newContext();

  try {
    const adminPage = await adminContext.newPage();
    await signIn(adminPage, demo.vendorAdmin.username, demo.vendorAdmin.password);
    await adminPage.goto('/vendor/pos');

    // The UI supplies the authenticated session. Select one already-owned catalogue item
    // from the product picker rather than creating another product or a stock ledger.
    await openWorkspaceLink(adminPage, 'Suppliers');
    await adminPage.getByRole('button', { name: 'Add Supplier' }).click();
    await adminPage.getByLabel('Supplier name').fill(supplierName);
    await adminPage.getByLabel('Payment terms').fill('30 days');
    await adminPage.getByLabel('Reason for change').fill('Browser procurement lifecycle acceptance');
    await adminPage.getByRole('button', { name: 'Create supplier' }).click();
    await expect(adminPage.getByRole('status')).toContainText('Supplier created.');

    const productsResponse = await adminPage.evaluate(async () => {
      const response = await fetch('/api/v1/vendor/products?page=0&size=100', { credentials: 'same-origin' });
      return { status: response.status, body: await response.json() };
    });
    expect(productsResponse.status).toBe(200);
    const product = productsResponse.body.items.find((item: { published?: boolean }) => item.published !== false);
    expect(product, 'the tenant has at least one catalogue product for supplier mapping').toBeTruthy();

    const supplierRow = adminPage.getByRole('row').filter({ hasText: supplierName });
    await expect(supplierRow).toBeVisible();
    await supplierRow.getByRole('button', { name: 'Manage product SKUs' }).click();
    const mapping = adminPage.getByRole('region', { name: 'Supplier product mapping' });
    await mapping.getByLabel('Tenant product').selectOption(String(product.id));
    await mapping.getByLabel('Supplier SKU').fill(supplierSku);
    await mapping.getByRole('button', { name: 'Save product mapping' }).click();
    await expect(adminPage.getByRole('status')).toContainText('Supplier SKU mapping saved.');

    await openWorkspaceLink(adminPage, 'Purchase Orders');
    await adminPage.getByRole('button', { name: 'Create Purchase Order' }).click();
    await adminPage.getByLabel('Supplier').selectOption({ label: supplierName });
    const productSelect = adminPage.getByLabel('Mapped product');
    await expect(productSelect.locator('option')).toContainText(product.name);
    await productSelect.selectOption(String(product.id));
    await adminPage.getByLabel('Ordered quantity').fill('4');
    await adminPage.getByLabel('Approved unit price').fill(Number(product.price).toFixed(2));
    await adminPage.getByLabel('Reason').fill('Create draft for browser procurement acceptance');
    await adminPage.getByRole('button', { name: 'Create Draft' }).click();
    const adminDetails = adminPage.getByRole('region', { name: 'Purchase order details' });
    await expect(adminDetails.getByRole('heading', { name: /DRAFT/ })).toBeVisible();
    await adminDetails.getByRole('button', { name: 'Submit' }).click();
    await expect(adminDetails.getByRole('heading', { name: /SUBMITTED/ })).toBeVisible();

    const operationsPage = await operationsContext.newPage();
    await signIn(operationsPage, demo.operationsManager.username, demo.operationsManager.password);
    await operationsPage.goto('/vendor/pos');
    await openWorkspaceLink(operationsPage, 'Purchase Orders');
    const operationsRow = operationsPage.getByRole('row').filter({ hasText: supplierName });
    await expect(operationsRow).toBeVisible();
    await operationsRow.getByRole('button', { name: 'View details' }).click();
    const operationsDetails = operationsPage.getByRole('region', { name: 'Purchase order details' });
    await expect(operationsDetails.getByRole('heading', { name: /SUBMITTED/ })).toBeVisible();
    await operationsDetails.getByRole('button', { name: 'Approve' }).click();
    await expect(operationsDetails.getByRole('heading', { name: /APPROVED/ })).toBeVisible();
    await operationsDetails.getByRole('button', { name: 'Mark Ordered' }).click();
    await expect(operationsDetails.getByRole('heading', { name: /ORDERED/ })).toBeVisible();

    const inventoryPage = await inventoryContext.newPage();
    await signIn(inventoryPage, demo.inventoryManager.username, demo.inventoryManager.password);
    await inventoryPage.goto('/vendor/pos');
    await openWorkspaceLink(inventoryPage, 'Purchase Orders');
    const inventoryRow = inventoryPage.getByRole('row').filter({ hasText: supplierName });
    await expect(inventoryRow).toBeVisible();
    await inventoryRow.getByRole('button', { name: 'View details' }).click();
    const inventoryDetails = inventoryPage.getByRole('region', { name: 'Purchase order details' });
    await expect(inventoryDetails.getByRole('heading', { name: /ORDERED/ })).toBeVisible();

    await inventoryDetails.getByRole('button', { name: 'Receive Items' }).click();
    let receipt = inventoryPage.getByRole('region', { name: 'Receive purchase order items' });
    await receipt.getByLabel('Quantity received').fill('2');
    await receipt.getByLabel('Reason').fill('First supplier delivery');
    await receipt.getByRole('button', { name: 'Accept receipt' }).click();
    await expect(inventoryDetails.getByRole('heading', { name: /PARTIALLY_RECEIVED/ })).toBeVisible();

    await inventoryDetails.getByRole('button', { name: 'Receive Items' }).click();
    receipt = inventoryPage.getByRole('region', { name: 'Receive purchase order items' });
    await receipt.getByLabel('Quantity received').fill('2');
    await receipt.getByLabel('Reason').fill('Final supplier delivery');
    await receipt.getByRole('button', { name: 'Accept receipt' }).click();
    await expect(inventoryDetails.getByRole('heading', { name: /CLOSED/ })).toBeVisible();
    await expect(inventoryDetails.getByText('Ordered: 4 · Received: 4 · Outstanding: 0')).toBeVisible();
  } finally {
    await Promise.all([
      adminContext.close(),
      operationsContext.close(),
      inventoryContext.close(),
    ]);
  }
});
