import { test, expect, type Page, type Locator } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { randomUUID } from 'node:crypto';
import { apiAs, demo, signIn } from './helpers';
import { createStockedProduct, openOrResume } from './pos-fixtures';

const TAGS=['wcag2a','wcag2aa','wcag21a','wcag21aa','wcag22aa'];

const CORE_VIEWPORTS = [
  { width: 390, height: 844 },
  { width: 768, height: 1024 },
  { width: 1280, height: 900 },
] as const;

async function scan(page:Page,label:string){
  const result=await new AxeBuilder({page}).withTags(TAGS).analyze();
  expect(result.violations.map(item=>({
    id:item.id,
    impact:item.impact,
    help:item.help,
    nodes:item.nodes.map(node=>({target:node.target,failureSummary:node.failureSummary})),
  })),label+' WCAG 2.2 AA violations').toEqual([]);
}

async function noOverflow(page:Page,label:string){
  const size=await page.evaluate(()=>({
    viewport:document.documentElement.clientWidth,
    document:document.documentElement.scrollWidth,
  }));
  expect(size.document,label+' horizontal overflow').toBeLessThanOrEqual(size.viewport);
}

async function scanAtCoreWidths(page:Page,label:string){
  for(const viewport of CORE_VIEWPORTS){
    await page.setViewportSize(viewport);
    await scan(page,label+' '+viewport.width+'px');
    await noOverflow(page,label+' '+viewport.width+'px');
  }
}

test('P3-01 customer transaction routes meet WCAG 2.2 AA at mobile and desktop widths',async({page})=>{
  await signIn(page,demo.customer.username,demo.customer.password);
  const routes=[
    ['/customer/dashboard','Customer dashboard'],
    ['/customer/purchases','Customer purchases'],
    ['/customer/cart','Customer cart'],
    ['/customer/reserved-cart','Customer checkout'],
    ['/customer/profile','Customer profile'],
  ] as const;
  for(const viewport of CORE_VIEWPORTS){
    await page.setViewportSize(viewport);
    for(const [route,label] of routes){
      await page.goto(route);
      await expect(page.getByRole('main')).toBeVisible();
      await page.waitForLoadState('networkidle').catch(()=>undefined);
      await scan(page,label+' '+viewport.width+'px');
      await noOverflow(page,label+' '+viewport.width+'px');
    }
  }
});

test('P3-01 vendor catalogue and employee workflows include accessible open forms',async({page})=>{
  await signIn(page,demo.vendorAdmin.username,demo.vendorAdmin.password);
  for(const viewport of CORE_VIEWPORTS){
    await page.setViewportSize(viewport);
    await page.goto('/vendor/pos/products');
    await expect(page.getByRole('heading',{name:'Manage products',level:2})).toBeVisible();
    await scan(page,'Vendor product workspace '+viewport.width+'px');
    await page.getByRole('button',{name:'Add product'}).click();
    await expect(page.getByRole('heading',{name:'New product'})).toBeVisible();
    await scan(page,'Vendor product editor '+viewport.width+'px');
    await page.getByRole('button',{name:'Cancel'}).click();

    await page.goto('/vendor/pos/employees');
    await expect(page.getByRole('button',{name:'Invite Employee'})).toBeVisible();
    await scan(page,'Vendor employee directory '+viewport.width+'px');
    await page.getByRole('button',{name:'Invite Employee'}).click();
    await expect(page.getByRole('heading',{name:'Invite employee'})).toBeVisible();
    await scan(page,'Vendor invitation form '+viewport.width+'px');
    await noOverflow(page,'Vendor invitation form '+viewport.width+'px');
  }
});

test('P3-01 cashier session and Platform Administration meet WCAG 2.2 AA',async({page})=>{
  await signIn(page,demo.cashier.username,demo.cashier.password);
  for(const viewport of CORE_VIEWPORTS){
    await page.setViewportSize(viewport);
    await page.goto('/vendor/pos');
    await expect(page.getByRole('heading',{name:'Open cashier session'})).toBeVisible();
    await scan(page,'Cashier session '+viewport.width+'px');
    await noOverflow(page,'Cashier session '+viewport.width+'px');
  }
  await page.getByRole('button',{name:'Sign out'}).click();
  await signIn(page,demo.platformAdmin.username,demo.platformAdmin.password);
  for(const viewport of CORE_VIEWPORTS){
    await page.setViewportSize(viewport);
    await page.goto('/platform');
    await expect(page.getByRole('navigation',{name:'Platform navigation'})).toBeVisible();
    await scan(page,'Platform Administration '+viewport.width+'px');
    await noOverflow(page,'Platform Administration '+viewport.width+'px');
  }
});



async function tabTo(page:Page,target:Locator,maximumTabs=100){
  const element=await target.elementHandle();
  expect(element,'keyboard target must exist before tab traversal').not.toBeNull();
  for(let step=0;step<maximumTabs;step++){
    if(await element!.evaluate(node=>node===document.activeElement))return;
    await page.keyboard.press('Tab');
  }
  throw new Error('Keyboard tab sequence did not reach the expected control.');
}

async function shiftTabTo(page:Page,target:Locator,maximumTabs=100){
  const element=await target.elementHandle();
  expect(element,'keyboard target must exist before reverse tab traversal').not.toBeNull();
  for(let step=0;step<maximumTabs;step++){
    if(await element!.evaluate(node=>node===document.activeElement))return;
    await page.keyboard.press('Shift+Tab');
  }
  throw new Error('Reverse keyboard tab sequence did not reach the expected control.');
}

async function scanRouteSet(
  page:Page,
  routes:readonly (readonly [string,string])[],
  actor:string,
  viewports:readonly {width:number;height:number}[]=CORE_VIEWPORTS
){
  for(const viewport of viewports){
    await page.setViewportSize(viewport);
    for(const [route,label] of routes){
      await page.goto(route);
      await expect(page.getByRole('main'),actor+' '+label+' main landmark').toBeVisible();
      await scan(page,actor+' '+label+' '+viewport.width+'px');
      await noOverflow(page,actor+' '+label+' '+viewport.width+'px');
    }
  }
}

test('P3-01 vendor operational workspaces meet WCAG 2.2 AA across mobile, tablet and desktop',async({page,browserName})=>{
  test.skip(browserName!=='chromium','Extended route matrix runs on Chromium; core routes run across all engines.');
  test.setTimeout(180_000);
  await signIn(page,demo.vendorAdmin.username,demo.vendorAdmin.password);
  const routes = [
    ['/vendor/pos/categories','Categories'],
    ['/vendor/pos/solar-packages','Solar packages'],
    ['/vendor/pos/stock','Stock receiving'],
    ['/vendor/pos/warehouses','Warehouses and transfers'],
    ['/vendor/pos/settings','Outlet settings'],
    ['/vendor/pos/roles','Roles and permissions'],
    ['/vendor/customers','Customer CRM'],
    ['/vendor/enquiries','Enquiries and leads'],
    ['/vendor/pos/site-surveys','Site surveys'],
    ['/vendor/pos/quotations','Quotations'],
    ['/vendor/shipments','Shipments'],
    ['/vendor/installations','Installations'],
    ['/vendor/service-requests','Service requests'],
    ['/vendor/warranty-claims','Warranty claims'],
    ['/vendor/service-visits','Engineer visits'],
    ['/vendor/online-returns','Online returns'],
    ['/vendor/pos/sales-history','POS sales history'],
    ['/vendor/pos/after-sales','POS returns'],
    ['/vendor/pos/refunds','POS refunds'],
    ['/vendor/pos/drawer-records','Drawer records'],
    ['/vendor/pos/shift-review','Supervisor shift review'],
    ['/vendor/pos/terminal-verification','Terminal verification'],
    ['/vendor/invoices','Vendor invoice register'],
    ['/vendor/reports','Vendor reports'],
  ] as const;
  await scanRouteSet(page,routes,'Vendor Admin');
});

test('P3-01 customer purchase and after-sales workspaces meet WCAG 2.2 AA at all breakpoints',async({page,browserName})=>{
  test.skip(browserName!=='chromium','Extended route matrix runs on Chromium; core routes run across all engines.');
  test.setTimeout(120_000);
  await signIn(page,demo.customer.username,demo.customer.password);
  const routes = [
    ['/customer/saved-carts','Saved carts'],
    ['/customer/quotations','Customer quotations'],
    ['/customer/installations','Customer installations'],
    ['/customer/service-requests','Customer service requests'],
    ['/customer/returns','Customer online returns'],
    ['/customer/warranties','Customer warranties'],
    ['/customer/warranty-claims','Customer warranty claims'],
    ['/customer/service-visits','Customer engineer visits'],
  ] as const;
  await scanRouteSet(page,routes,'Global customer');
});

test('P3-01 vendor create and invitation forms remain keyboard reachable and dismissible',async({page,browserName})=>{
  test.skip(browserName!=='chromium','Keyboard route traversal is covered on Chromium; drawer keyboard behavior runs across all engines.');
  test.setTimeout(60_000);
  await signIn(page,demo.vendorAdmin.username,demo.vendorAdmin.password);
  await page.setViewportSize({width:390,height:844});
  await page.goto('/vendor/pos/products');
  await expect(page.getByRole('heading',{name:'Manage products',level:2})).toBeVisible();
  const addProduct=page.getByRole('button',{name:'Add product',exact:true});
  await expect(addProduct).toBeVisible();
  await tabTo(page,addProduct);
  await expect(addProduct).toBeFocused();
  await page.keyboard.press('Enter');
  const productDialog=page.getByRole('heading',{name:'New product'});
  await expect(productDialog).toBeVisible();
  await expect(page.getByRole('textbox',{name:'Product name',exact:true})).toBeVisible();
  await scan(page,'Keyboard-opened product form');
  const productCancel=page.getByRole('button',{name:'Cancel',exact:true}).last();
  await expect(productCancel).toBeVisible();
  await tabTo(page,productCancel);
  await expect(productCancel).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(productDialog).toBeHidden();

  await page.goto('/vendor/pos/employees');
  await expect(page.getByRole('heading',{name:/Employees/i,level:1})).toBeVisible();
  const invite=page.getByRole('button',{name:'Invite Employee',exact:true});
  await expect(invite).toBeVisible();
  await tabTo(page,invite);
  await expect(invite).toBeFocused();
  await expect(invite).toHaveAttribute('aria-expanded','false');
  await page.keyboard.press('Enter');

  const inviteForm=page.locator('#invite-employee-form');
  const inviteHeading=page.getByRole('heading',{name:'Invite employee'});
  const employeeEmail=page.getByLabel('Employee email',{exact:true});
  await expect(invite).toHaveAttribute('aria-expanded','true');
  await expect(inviteForm).toBeVisible();
  await expect(inviteHeading).toBeVisible();
  await expect(employeeEmail).toBeVisible();
  await scan(page,'Keyboard-opened employee invitation form');

  // The invitation is an inline form, not a modal: the trigger is its
  // accessible expand/collapse control and therefore the keyboard close path.
  await tabTo(page,employeeEmail);
  await expect(employeeEmail).toBeFocused();
  await page.keyboard.press('Shift+Tab');
  await expect(invite).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(inviteForm).toBeHidden();
  await expect(invite).toHaveAttribute('aria-expanded','false');
});


test('P3-01 POS cashier can complete a sale using the keyboard and access the receipt',async({page,browserName})=>{
  test.skip(browserName!=='chromium','The end-to-end keyboard sale runs on Chromium; axe route scans run across all engines.');
  test.setTimeout(180_000);

  const token=await signIn(page,demo.vendorAdmin.username,demo.vendorAdmin.password);
  const employees=await apiAs(page,token,'/api/v1/vendor/employees');
  expect(employees.status).toBe(200);
  const cashier=employees.body.find((row:{username:string})=>row.username===demo.vendorAdmin.username);
  const registerId=cashier?.registerIds?.[0];
  expect(registerId,'vendor admin must have an assigned register for the POS keyboard journey').toBeTruthy();

  const sku='P301-'+randomUUID().slice(0,8).toUpperCase();
  const product=await createStockedProduct(page,token,sku,8.5,'P3-01 keyboard-only cashier sale');
  const sessionId=await openOrResume(page,token,Number(registerId));
  expect(sessionId).toBeTruthy();

  await page.goto('/vendor/pos');
  await page.setViewportSize({width:390,height:844});
  const menuToggle=page.getByRole('button',{name:'Open workspace menu',exact:true});
  // Focus the known drawer trigger explicitly; page-wide Tab traversal is
  // covered by the form journeys below and is unstable across mobile emulation.
  await menuToggle.focus();
  await expect(menuToggle).toBeFocused();
  // Enter activates a focused native button and is supported consistently
  // across the Chromium, Firefox and WebKit keyboard test environments.
  await page.keyboard.press('Enter');
  // The accessible name changes to "Close workspace menu" when the drawer opens;
  // use the stable control locator for its expanded-state assertion.
  await expect(page.locator('button.workspace-menu-toggle')).toHaveAttribute('aria-expanded','true');
  const menu=page.getByRole('dialog',{name:'Workspace menu'});
  await expect(menu).toBeVisible();
  const navigation=page.getByRole('navigation',{name:'Workspace sections'});
  const closeMenu=page.getByRole('button',{name:'Close workspace navigation',exact:true});
  await expect(closeMenu).toBeFocused();
  const lastMenuControl=navigation.locator('a[href]:visible, button:not([disabled]):visible').last();
  await page.keyboard.press('Shift+Tab');
  await expect(lastMenuControl).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(closeMenu).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(menuToggle).toHaveAttribute('aria-expanded','false');
  await expect(menuToggle).toBeFocused();

  await scanAtCoreWidths(page,'POS cashier session selection');
  await page.setViewportSize({width:1280,height:900});
  const resume=page.getByRole('button',{name:'Resume register '+registerId,exact:true});
  await expect(resume).toBeVisible();
  await tabTo(page,resume);
  await expect(resume).toBeFocused();
  await page.keyboard.press('Enter');

  const search=page.getByRole('textbox',{name:'Search name, SKU or scan barcode'});
  await expect(search).toBeVisible();
  await scanAtCoreWidths(page,'POS active cashier catalogue');
  await page.setViewportSize({width:1280,height:900});
  await tabTo(page,search);
  await page.keyboard.type(product.sku);
  await page.keyboard.press('Enter');
  await expect(page.getByText('Added '+product.name,{exact:true})).toBeVisible();
  await expect(search).toBeFocused();

  const currentBill=page.getByRole('link',{name:'Current Bill',exact:true});
  await expect(currentBill).toBeVisible();
  await shiftTabTo(page,currentBill);
  await expect(currentBill).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading',{name:'Current sale',exact:true})).toBeVisible();
  await expect(page.locator('#main-content')).toBeFocused();
  await scanAtCoreWidths(page,'POS current bill with an item');

  await page.setViewportSize({width:1280,height:900});
  const cash=page.getByLabel('Cash received',{exact:true});
  await tabTo(page,cash);
  await page.keyboard.type('20.00');
  await expect(page.getByText(/Cash covers the estimated bill\./)).toBeVisible();
  const complete=page.getByRole('button',{name:'Complete cash sale',exact:true});
  await expect(complete).toBeEnabled();
  await tabTo(page,complete);
  await expect(complete).toBeFocused();
  await page.keyboard.press('Enter');

  const receipt=page.getByRole('region',{name:'Sale receipt'});
  await expect(receipt).toBeVisible();
  await expect(receipt.getByRole('heading').first()).toContainText('Receipt');
  await expect(page.locator('#main-content')).toBeFocused();
  await scanAtCoreWidths(page,'POS completed sale receipt');
});
