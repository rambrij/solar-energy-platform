import {cleanup,fireEvent,render,screen,waitFor,within} from '@testing-library/react';
import {afterEach,beforeEach,describe,expect,it,vi} from 'vitest';
import PlatformApp from './PlatformApp';
import {useSession} from './session';
import {platformApi} from './api';

vi.mock('./api',()=>({platformApi:vi.fn()}));
vi.mock('./session',()=>({useSession:vi.fn(),signOut:vi.fn()}));

const account={username:'admin@platform.test',tenantId:null,branchId:null,membershipId:null,availableActorTypes:['PLATFORM'],actorType:'PLATFORM' as const,permissions:['PLATFORM_TENANT_VIEW','PLATFORM_TENANT_CREATE','PLATFORM_TENANT_UPDATE','PLATFORM_TENANT_SUSPEND','PLATFORM_TENANT_CLOSE','PLATFORM_PLAN_MANAGE','PLATFORM_SUBSCRIPTION_VIEW','PLATFORM_SUBSCRIPTION_ADJUST','PLATFORM_ANALYTICS_VIEW','PLATFORM_AUDIT_VIEW','PLATFORM_SUPPORT_ACCESS','PLATFORM_CONFIG_MANAGE']};
beforeEach(()=>{
 vi.clearAllMocks();
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account,error:null} as ReturnType<typeof useSession>);
 vi.mocked(platformApi).mockImplementation(async(path)=>path==='/subscription-plans'?[]:path.startsWith('/audit')?{items:[],totalElements:0,totalPages:0,page:0}:path.startsWith('/tenants?')?{items:[],totalElements:0,totalPages:0,page:0}:path==='/support-access'?[]:path==='/configuration'?[]:{tenantStatuses:[]});
});
afterEach(()=>{cleanup();vi.restoreAllMocks();window.history.replaceState({},'','/platform');});

describe('PlatformApp',()=>{
 it('adds missing default offers without changing an existing or retired offer',async()=>{
  window.history.replaceState({},'','/platform#plans');
  const saved=[{id:99,planKey:'basic-monthly',displayName:'Custom Basic',active:false,currentVersion:1,versions:[]}];
  vi.mocked(platformApi).mockImplementation(async(_path,method,body)=>{
   if(method==='POST'){
    const offer=body as {planKey:string;displayName:string};
    saved.push({...offer,id:saved.length,active:true,currentVersion:1,versions:[]});
   }
   return [...saved];
  });
  render(<PlatformApp/>);
  await screen.findByRole('heading',{name:/Custom Basic/});
  fireEvent.click(screen.getByRole('button',{name:'Add default plans'}));
  await screen.findByText('Default plans are available. Existing plans were kept.');
  const added=vi.mocked(platformApi).mock.calls.filter(call=>call[1]==='POST').map(call=>call[2]);
  expect(added).toHaveLength(9);
  expect(added).toContainEqual(expect.objectContaining({planKey:'trial',price:0,trialEligible:true,maxUsers:1}));
  expect(added).toContainEqual(expect.objectContaining({planKey:'enterprise-quarterly',price:26997,billingInterval:'QUARTERLY'}));
  expect(saved.find(plan=>plan.planKey==='basic-monthly')).toMatchObject({active:false,displayName:'Custom Basic'});
 });
 it('requires confirmation to delete an offer and can restore it with its history',async()=>{
  window.history.replaceState({},'','/platform#plans');
  const plan={id:9,planKey:'basic-monthly',displayName:'Basic',active:true,currentVersion:2,versions:[]};
  vi.mocked(platformApi).mockImplementation(async(_path,method,body)=>{
   if(method==='PATCH')plan.active=(body as {active:boolean}).active;
   return [{...plan}];
  });
  render(<PlatformApp/>);
  fireEvent.click(await screen.findByRole('button',{name:'Delete plan'}));
  expect(platformApi).not.toHaveBeenCalledWith('/subscription-plans/9/active','PATCH',{active:false});
  fireEvent.click(screen.getByRole('button',{name:'Confirm delete'}));
  fireEvent.click(await screen.findByRole('button',{name:'Restore plan'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/subscription-plans/9/active','PATCH',{active:true}));
  expect(screen.getByText(/Current version 2/)).toBeTruthy();
 });
 it('lets the platform configuration administrator replace the active online seller',async()=>{
  window.history.replaceState({},'','/platform#tenants');
  let selected='first-vendor';
  vi.mocked(platformApi).mockImplementation(async(path,method,body)=>{
   if(path==='/configuration'){
    if(method==='PUT')selected=(body as {value:string}).value;
    return [{key:'MARKETPLACE.ONLINE_VENDOR',value:selected}];
   }
   return {items:[
    {id:1,slug:'first-vendor',name:'First Vendor',legalName:'First',lifecycleStatus:'ACTIVE'},
    {id:2,slug:'new-vendor',name:'New Vendor',legalName:'New',lifecycleStatus:'ACTIVE'},
    {id:3,slug:'suspended-vendor',name:'Suspended Vendor',legalName:'Suspended',lifecycleStatus:'SUSPENDED'}
   ],page:0,totalElements:3,totalPages:1};
  });
  render(<PlatformApp/>);
  const first=within(await screen.findByRole('row',{name:/First Vendor/}));
  await first.findByText('Online seller');
  expect(within(screen.getByRole('row',{name:/Suspended Vendor/})).queryByRole('button',{name:'Set as online seller'})).toBeNull();
  const replacement=within(screen.getByRole('row',{name:/New Vendor/}));
  fireEvent.click(replacement.getByRole('button',{name:'Set as online seller'}));
  await replacement.findByText('Online seller');
  expect(first.getByRole('button',{name:'Set as online seller'})).toBeTruthy();
  expect(platformApi).toHaveBeenCalledWith('/configuration','PUT',{
   key:'MARKETPLACE.ONLINE_VENDOR',category:'MARKETPLACE',value:'new-vendor',sensitive:false
  });
 });
 it('renders a platform-only control plane',async()=>{
  render(<PlatformApp/>);
  expect(screen.getByText('Platform Super Admin')).toBeTruthy();
  expect(screen.queryByText(account.username)).toBeNull();
  expect(screen.queryByText('Store POS')).toBeNull();
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/dashboard'));
 });
 it('opens the catalogue before showing the create form',async()=>{
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:/Subscription plans/}));
  expect(screen.getByRole('heading',{name:'Plan catalogue'})).toBeTruthy();
  expect(screen.queryByLabelText('Plan key')).toBeNull();
  fireEvent.click(screen.getByRole('button',{name:'Create subscription plan'}));
  expect(screen.getByLabelText('Plan key')).toBeTruthy();
 });
 it('graphs every lifecycle status returned by the server, including zero counts',async()=>{
  vi.mocked(platformApi).mockResolvedValue({
   tenantStatuses:[{status:'UNDER_REVIEW',count:4},{status:'ACTIVE',count:7},{status:'SUSPENDED',count:0}],
   subscriptionStatuses:[]
  });
  render(<PlatformApp/>);
  const chart=await screen.findByRole('list',{name:'Tenant counts by lifecycle status'});
  expect(within(chart).getAllByRole('listitem').map(item=>item.textContent)).toEqual(['under review4','active7','suspended0']);
 });
 it('shows aggregated subscription statuses on the overview',async()=>{
  vi.mocked(platformApi).mockResolvedValue({tenantStatuses:[],subscriptionStatuses:[{status:'ACTIVE',count:3},{status:'GRACE_PERIOD',count:2}]});
  render(<PlatformApp/>);
  const metrics=await screen.findByRole('region',{name:'Subscriptions by status'});
  expect(metrics.textContent).toContain('ACTIVE3');
  expect(metrics.textContent).toContain('GRACE PERIOD2');
 });
 it('filters platform audit events and browses older pages with request metadata',async()=>{
  const entry={id:7,actor:account.username,action:'TENANT_UPDATED',resourceType:'TENANT',
   resourceId:'12',tenantId:12,reason:'Profile reviewed',outcome:'SUCCESS',
   correlationId:'request-123',occurredAt:'2026-11-01T12:00:00Z'};
  vi.mocked(platformApi).mockImplementation(async(path)=>{
   const params=new URLSearchParams(path.split('?')[1]);
   const page=Number(params.get('page'));
   return {items:params.has('tenantId')?[entry]:[],page,totalPages:2,totalElements:51};
  });
  window.history.replaceState({},'','/platform#audit');
  render(<PlatformApp/>);
  await screen.findByText('No audit events on this page.');
  fireEvent.click(screen.getByRole('button',{name:'Next page'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/audit?page=1&size=50'));
  fireEvent.change(screen.getByLabelText('Tenant ID'),{target:{value:'12'}});
  fireEvent.click(screen.getByRole('button',{name:'Filter audit events'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/audit?page=0&size=50&tenantId=12'));
  expect(await screen.findByText('request-123')).toBeTruthy();
  expect(screen.getByText('SUCCESS')).toBeTruthy();
  fireEvent.click(screen.getByRole('button',{name:'Next page'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/audit?page=1&size=50&tenantId=12'));
  await screen.findByText('Page 2 of 2');
  fireEvent.click(screen.getByRole('button',{name:'Clear filter'}));
  await screen.findByText('No audit events on this page.');
  expect(platformApi).toHaveBeenLastCalledWith('/audit?page=0&size=50');
 });
 it('disables mock subscription reminders through the platform configuration endpoint',async()=>{
  window.history.replaceState({},'','/platform#configuration');
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:'Configure Mock subscription reminder adapter'}));
  fireEvent.change(screen.getByLabelText('Mock subscription reminder adapter'),{target:{value:'DISABLED'}});
  fireEvent.click(screen.getByRole('button',{name:'Save configuration'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/configuration','PUT',expect.objectContaining({
   key:'INTEGRATION.MOCK_SUBSCRIPTION_MAIL.ADAPTER',category:'INTEGRATION',value:'DISABLED',sensitive:false,
  })));
 });
 it('shows tenant onboarding and submits the initial Vendor Admin details',async()=>{
  vi.mocked(platformApi).mockImplementation(async(path)=>{
   if(path.startsWith('/tenants?'))return {items:[],totalElements:0,totalPages:0,page:0};
   return {tenant:{id:11,slug:'demo-vendor',name:'Demo Vendor',legalName:'Demo Vendor Ltd',lifecycleStatus:'PENDING'},invitationToken:'one-time-invitation-token',invitationEmailRecipient:'contact@demo.test'};
  });
  render(<PlatformApp/>);
  fireEvent.click(screen.getAllByRole('button',{name:/tenants/i})[0]);
  expect(screen.queryByLabelText('Store slug')).toBeNull();
  fireEvent.click(screen.getByRole('button',{name:'Onboard vendor tenant'}));
  fireEvent.change(screen.getByLabelText('Store slug'),{target:{value:'demo-vendor'}});
  fireEvent.change(screen.getByLabelText('Display name'),{target:{value:'Demo Vendor'}});
  fireEvent.change(screen.getByLabelText('Legal name'),{target:{value:'Demo Vendor Ltd'}});
  fireEvent.change(screen.getByLabelText('Initial Vendor Admin email'),{target:{value:'admin@demo.test'}});
  fireEvent.change(screen.getByLabelText('Contact email'),{target:{value:'contact@demo.test'}});
  fireEvent.click(screen.getByLabelText('Record confirmed vendor terms acceptance'));
  fireEvent.click(screen.getByRole('button',{name:'Create vendor tenant'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/tenants','POST',expect.objectContaining({slug:'demo-vendor',initialVendorAdminUsername:'admin@demo.test',termsAccepted:true})));
  expect(await screen.findByText('one-time-invitation-token')).toBeTruthy();
  expect(screen.getByText('contact@demo.test')).toBeTruthy();
  expect(screen.getByRole('link',{name:'http://localhost:8025'})).toBeTruthy();
 });
 it('reviews and approves a pending tenant with a reason for each transition',async()=>{
  window.history.replaceState({},'','/platform#tenants');
  let lifecycleStatus='PENDING';
  vi.mocked(platformApi).mockImplementation(async(path,method,body)=>{
   if(method==='POST')lifecycleStatus=(body as {status:string}).status;
   if(path.startsWith('/tenants?'))return {
    items:[{id:12,slug:'solar',name:'Solar Vendor',legalName:'Solar Ltd',lifecycleStatus}],totalElements:1,totalPages:1,page:0
   };
   return [];
  });
  render(<PlatformApp/>);
  expect(screen.queryByRole('button',{name:'Approve and activate'})).toBeNull();
  fireEvent.click(await screen.findByRole('button',{name:'Start review'}));
  expect((screen.getByRole('button',{name:'Confirm status change'}) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getByLabelText(/Reason for moving Solar Vendor/),{target:{value:'Review started'}});
  fireEvent.click(screen.getByRole('button',{name:'Confirm status change'}));
  fireEvent.click(await screen.findByRole('button',{name:'Approve and activate'}));
  fireEvent.change(screen.getByLabelText(/Reason for moving Solar Vendor/),{target:{value:'Review passed'}});
  fireEvent.click(screen.getByRole('button',{name:'Confirm status change'}));
  await within(screen.getByRole('row',{name:/Solar Vendor/})).findByText('ACTIVE');
  expect(platformApi).toHaveBeenCalledWith('/tenants/12/lifecycle','POST',{status:'UNDER_REVIEW',reason:'Review started'});
  expect(platformApi).toHaveBeenCalledWith('/tenants/12/lifecycle','POST',{status:'ACTIVE',reason:'Review passed'});
 });
 it('opens an existing vendor profile and records terms via the authorized update endpoint',async()=>{
  vi.mocked(platformApi).mockImplementation(async(path)=>path.startsWith('/tenants?')?
   {items:[{id:12,slug:'solar',name:'Solar',legalName:'Solar Ltd',lifecycleStatus:'UNDER_REVIEW'}],totalElements:1,totalPages:1,page:0}:
   {tenantStatuses:[]});
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:/^Tenants/}));
  fireEvent.click(await screen.findByRole('button',{name:'Edit profile'}));
  expect(screen.getByRole('heading',{name:'Edit vendor profile'})).toBeTruthy();
  fireEvent.change(screen.getByLabelText('Contact phone'),{target:{value:'5550100'}});
  fireEvent.click(screen.getByLabelText('Record confirmed vendor terms acceptance'));
  fireEvent.click(screen.getByRole('button',{name:'Save vendor profile'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/tenants/12','PATCH',
   expect.objectContaining({contactPhone:'5550100',termsAccepted:true})));
 });
 it('shows the saved terms for each historical plan version',async()=>{
  const shared={currency:'INR',billingInterval:'MONTHLY',maxStorageMb:1024,maxBranches:1,maxWarehouses:0,
   taxMetadata:'{}',trialEligible:false,createdAt:'2026-11-01T12:00:00Z'};
  const versions=[
   {...shared,version:2,price:'999',maxUsers:10,graceDays:14,invoiceDescription:'New plan terms',
    createdBy:'current@platform.test',entitlements:'{"features":{"POS":true}}'},
   {...shared,version:1,price:'799',maxUsers:5,graceDays:7,invoiceDescription:'Original plan terms',
    createdBy:'original@platform.test',entitlements:'{"features":{"POS":false}}'},
  ];
  vi.mocked(platformApi).mockImplementation(async(path)=>path==='/subscription-plans'?
   [{id:1,planKey:'starter',displayName:'Starter',active:true,currentVersion:2,versions}]:{tenantStatuses:[]});
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:/subscription plans/i}));
  const current=await screen.findByText('v2 · INR 999 · MONTHLY');
  const original=screen.getByText('v1 · INR 799 · MONTHLY');
  fireEvent.click(original);
  const history=within(original.closest('details')!);
  expect(history.getByText('Original plan terms')).toBeTruthy();
  expect(history.getByText('original@platform.test')).toBeTruthy();
  expect(history.getByText('7 days')).toBeTruthy();
  expect(history.getByText('{"features":{"POS":false}}')).toBeTruthy();
  expect(history.queryByText('New plan terms')).toBeNull();
  expect(within(current.closest('details')!).getByText('14 days')).toBeTruthy();
 });
 it('prefills the current plan and submits a new version to the revision endpoint',async()=>{
  const current={version:2,price:'999',currency:'INR',billingInterval:'MONTHLY',maxUsers:5,maxStorageMb:1024,maxBranches:1,maxWarehouses:0,entitlements:'{"features":{"POS":true}}',trialEligible:true,graceDays:7,taxMetadata:'{}',invoiceDescription:'Starter subscription'};
  vi.mocked(platformApi).mockImplementation(async(path)=>path==='/subscription-plans'?
   [{id:1,planKey:'starter',displayName:'Starter',active:true,currentVersion:2,versions:[current]}]:{tenantStatuses:[]});
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:/subscription plans/i}));
  fireEvent.click(await screen.findByRole('button',{name:'Edit plan'}));
  expect(screen.getByRole('heading',{name:'Revise subscription plan'})).toBeTruthy();
  const trial=screen.getByRole('checkbox',{name:'Eligible for trial'}) as HTMLInputElement;
  expect(trial.checked).toBe(true);
  fireEvent.click(trial);
  expect((screen.getByRole('checkbox',{name:'Point of sale'}) as HTMLInputElement).checked).toBe(true);
  fireEvent.click(screen.getByRole('checkbox',{name:'Catalogue'}));
  fireEvent.change(screen.getByLabelText('Price'),{target:{value:'1099'}});
  fireEvent.click(screen.getByRole('button',{name:'Update plan'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/subscription-plans/1/versions','PUT',
   expect.objectContaining({planKey:'starter',price:1099,trialEligible:false,entitlements:'{"features":{"POS":true,"CATALOG":true}}'})));
 });
 it('requires a reason and revokes the selected active support grant',async()=>{
  const grant={id:7,tenantId:1,actor:account.username,purpose:'Investigation',ticketReference:'T-7',
   grantedAt:'2026-12-01T10:00:00Z',expiresAt:'2026-12-01T12:00:00Z',active:true};
  let revoked=false;
  vi.mocked(platformApi).mockImplementation(async(path)=>{
   if(path==='/support-access/7/revoke'){revoked=true;return {};}
   if(path==='/support-access')return [revoked?{...grant,active:false,
    revokedAt:'2026-12-01T11:00:00Z',revokedBy:'support@platform.test'}:grant];
   return {tenantStatuses:[]};
  });
  render(<PlatformApp/>);
  fireEvent.click(screen.getByRole('button',{name:/support access/i}));
  fireEvent.click(await screen.findByRole('button',{name:'Revoke'}));
  fireEvent.change(screen.getByLabelText('Revocation reason'),{target:{value:'  Investigation complete  '}});
  fireEvent.click(screen.getByRole('button',{name:'Revoke support grant'}));
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/support-access/7/revoke','POST',{reason:'Investigation complete'}));
  expect(await screen.findByText('Support grant revoked.')).toBeTruthy();
  expect(await screen.findByText('support@platform.test')).toBeTruthy();
  expect(screen.getByText('Revoked')).toBeTruthy();
  expect(screen.queryByRole('button',{name:'Revoke'})).toBeNull();
 });
 it('hides tenant creation and plan mutation forms from view-only platform roles',async()=>{
  vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{...account,permissions:['PLATFORM_TENANT_VIEW','PLATFORM_SUBSCRIPTION_VIEW']},error:null} as ReturnType<typeof useSession>);
  vi.mocked(platformApi).mockImplementation(async(path)=>path.includes('/tenants?')?{items:[],totalElements:0,totalPages:0,page:0}:path.endsWith('/subscription-plans')?[]:{tenantStatuses:[]});
  render(<PlatformApp/>);
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith(expect.stringContaining('/tenants?')));
  expect(screen.queryByText('Create vendor tenant')).toBeNull();
  fireEvent.click(screen.getAllByRole('button',{name:/subscription plans/i})[0]);
  await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/subscription-plans'));
  expect(screen.queryByText('Save plan version')).toBeNull();
 });

});


it('restores direct platform page fragments and exposes the active page accessibly', async()=>{
 window.history.replaceState({},'','/platform#audit');
 render(<PlatformApp/>);
 const audit=screen.getByRole('button',{name:/platform audit/i});
 expect(audit.getAttribute('aria-current')).toBe('page');
 await waitFor(()=>expect(platformApi).toHaveBeenCalledWith('/audit?page=0&size=50'));
 expect(screen.getByRole('navigation',{name:'Breadcrumb'}).querySelector('[aria-current="page"]')?.textContent).toBe('Platform audit');
});

it('updates the platform location and follows browser back navigation without exposing forbidden pages', async()=>{
 window.history.replaceState({},'','/platform');
 render(<PlatformApp/>);
 const overview=screen.getByRole('button',{name:/overview/i});
 await waitFor(()=>expect(overview.getAttribute('aria-current')).toBe('page'));
 fireEvent.click(screen.getAllByRole('button',{name:/tenants/i})[0]);
 expect(window.location.hash).toBe('#tenants');
 expect(screen.getAllByRole('button',{name:/tenants/i})[0].getAttribute('aria-current')).toBe('page');
 fireEvent.click(screen.getAllByRole('button',{name:/subscription plans/i})[0]);
 expect(window.location.hash).toBe('#plans');
 window.history.back();
 await waitFor(()=>expect(window.location.hash).toBe('#tenants'));
 await waitFor(()=>expect(screen.getAllByRole('button',{name:/tenants/i})[0].getAttribute('aria-current')).toBe('page'));
});

it('repairs a direct URL to an inaccessible platform page using only authorized navigation', async()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{...account,permissions:['PLATFORM_ANALYTICS_VIEW']},error:null} as ReturnType<typeof useSession>);
 window.history.replaceState({},'','/platform#identities');
 render(<PlatformApp/>);
 const overview=screen.getByRole('button',{name:/overview/i});
 await waitFor(()=>expect(overview.getAttribute('aria-current')).toBe('page'));
 expect(window.location.hash).toBe('#dashboard');
 expect(screen.queryByRole('button',{name:/platform identities/i})).toBeNull();
});
