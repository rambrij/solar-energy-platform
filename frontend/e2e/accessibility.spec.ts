import { test, expect, type Page, type Locator } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { demo, signIn } from './helpers';

const TAGS=['wcag2a','wcag2aa','wcag21a','wcag21aa','wcag22aa'];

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

test('P3-01 customer transaction routes meet WCAG 2.2 AA at mobile and desktop widths',async({page})=>{
  await signIn(page,demo.customer.username,demo.customer.password);
  const routes=[
    ['/customer/dashboard','Customer dashboard'],
    ['/customer/purchases','Customer purchases'],
    ['/customer/cart','Customer cart'],
    ['/customer/reserved-cart','Customer checkout'],
    ['/customer/profile','Customer profile'],
  ] as const;
  for(const viewport of [{width:390,height:844},{width:1280,height:900}]){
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
  for(const viewport of [{width:390,height:844},{width:1280,height:900}]){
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
  for(const viewport of [{width:390,height:844},{width:1280,height:900}]){
    await page.setViewportSize(viewport);
    await page.goto('/vendor/pos');
    await expect(page.getByRole('heading',{name:'Open cashier session'})).toBeVisible();
    await scan(page,'Cashier session '+viewport.width+'px');
    await noOverflow(page,'Cashier session '+viewport.width+'px');
  }
  await page.getByRole('button',{name:'Sign out'}).click();
  await signIn(page,demo.platformAdmin.username,demo.platformAdmin.password);
  for(const viewport of [{width:390,height:844},{width:1280,height:900}]){
    await page.setViewportSize(viewport);
    await page.goto('/platform');
    await expect(page.getByRole('navigation',{name:'Platform navigation'})).toBeVisible();
    await scan(page,'Platform Administration '+viewport.width+'px');
    await noOverflow(page,'Platform Administration '+viewport.width+'px');
  }
});


const CORE_VIEWPORTS = [
  { width: 390, height: 844 },
  { width: 1280, height: 900 },
] as const;
const TABLET_VIEWPORTS = [{ width: 768, height: 1024 }] as const;

async function tabTo(page:Page,target:Locator,maximumTabs=100){
  const element=await target.elementHandle();
  expect(element,'keyboard target must exist before tab traversal').not.toBeNull();
  for(let step=0;step<maximumTabs;step++){
    if(await element!.evaluate(node=>node===document.activeElement))return;
    await page.keyboard.press('Tab');
  }
  throw new Error('Keyboard tab sequence did not reach the expected control.');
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
  await scanRouteSet(page,routes.slice(0,3),'Vendor Admin tablet',TABLET_VIEWPORTS);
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
  await scanRouteSet(page,routes.slice(0,2),'Global customer tablet',TABLET_VIEWPORTS);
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
