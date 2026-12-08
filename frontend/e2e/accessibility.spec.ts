import { test, expect, type Page } from '@playwright/test';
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
    await expect(page.getByRole('heading',{name:'Manage Products',level:1})).toBeVisible();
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
