import {act,renderHook,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,describe,expect,it,vi} from 'vitest';
import {authenticatedFetch,changePassword,refreshVendorEntitlements,restoreSession,resendCustomerEmailVerification,signIn,signOut,switchActorContext,useSession,verifyCustomerEmail,type ActorType} from './session';

function response(body:unknown,status=200){
 return {ok:status>=200&&status<300,status,json:vi.fn().mockResolvedValue(body)} as unknown as Response;
}
const account=(actorType:'PLATFORM'|'VENDOR'|'CUSTOMER'='VENDOR',permissions=['POS_VIEW'],tenantId:number|null=actorType==='VENDOR'?8:null,display:Record<string,string>={})=>({
 username:'actor@example.test',tenantId,branchId:actorType==='VENDOR'?80:null,
 membershipId:actorType==='VENDOR'?`${tenantId}:actor@example.test`:null,
 ...display,permissions,actorType,
 availableActorTypes:[actorType]
});
function authMe(value=account()){
 return response(value);
}
function loginSequence(fetchMock:ReturnType<typeof vi.fn>,active=account()){
 fetchMock.mockResolvedValueOnce(response({token:'csrf-login'}))
  .mockResolvedValueOnce(response({accessToken:'access-token',account:active}))
  .mockResolvedValueOnce(authMe(active));
}

describe('canonical authenticated session snapshot',()=>{
 beforeEach(()=>{vi.stubGlobal('fetch',vi.fn());});
 afterEach(()=>{vi.unstubAllGlobals();vi.restoreAllMocks();window.history.replaceState({},'','/');});

 it('accepts authenticated vendor and assigned branch labels from /auth/me',async()=>{
  const fetchMock=vi.mocked(fetch);
  const enriched=account('VENDOR',['POS_VIEW'],8,{vendorName:'Helio Rural Energy',branchName:'North Depot'});
  loginSequence(fetchMock,enriched);
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  expect(result.current.account?.vendorName).toBe('Helio Rural Energy');
  expect(result.current.account?.branchName).toBe('North Depot');
 });
 it('uses the exact backend Account record from /auth/me, not the login payload, and loads it once',async()=>{
  const fetchMock=vi.mocked(fetch);
  const loginAccount=account('VENDOR',['POS_VIEW']);
  const authoritativeAccount=account('VENDOR',['POS_VIEW','PRODUCT_VIEW']);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-login'}))
   .mockResolvedValueOnce(response({accessToken:'access-token',account:loginAccount}))
   .mockResolvedValueOnce(authMe(authoritativeAccount));
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  expect(result.current.status).toBe('authenticated');
  expect(result.current.account).toEqual(authoritativeAccount);
  expect(result.current.account?.permissions).toEqual(['POS_VIEW','PRODUCT_VIEW']);
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/auth/me')).toHaveLength(1);
 });

 it('does not issue a Customer session before email verification is complete',async()=>{
  const fetchMock=vi.mocked(fetch);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-register'})).mockResolvedValueOnce(response({emailVerificationRequired:true},202));
  const {result}=renderHook(()=>useSession());
  await signIn('new-buyer@example.test','safe-test-password',true);
  expect(result.current.status).toBe('anonymous');expect(result.current.account).toBeNull();
  expect(fetchMock.mock.calls.map(([url])=>url)).toEqual(['/api/v1/auth/csrf','/api/v1/auth/register']);
 });

 it('sends verification and resend requests through the CSRF-protected auth API',async()=>{
  const fetchMock=vi.mocked(fetch);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-verify'})).mockResolvedValueOnce(response({verified:true}));
  await verifyCustomerEmail('A'.repeat(43));
  expect(fetchMock.mock.calls[1][0]).toBe('/api/v1/auth/email-verification/verify');
  expect(JSON.parse(String(fetchMock.mock.calls[1][1]?.body))).toEqual({token:'A'.repeat(43)});
  fetchMock.mockResolvedValueOnce(response({token:'csrf-resend'})).mockResolvedValueOnce(response({accepted:true},202));
  await resendCustomerEmailVerification('buyer@example.test');
  expect(fetchMock.mock.calls.at(-1)?.[0]).toBe('/api/v1/auth/email-verification/resend');
 });

 it('changes the password through CSRF-protected auth and adopts the replacement access token',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock,account('CUSTOMER',['CUSTOMER'],null));
  await signIn('actor@example.test','safe-test-password');
  const next=account('CUSTOMER',['CUSTOMER'],null);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-password'}))
   .mockResolvedValueOnce(response({accessToken:'replacement-access-token',account:next}))
   .mockResolvedValueOnce(authMe(next));
  const {result}=renderHook(()=>useSession());
  await act(async()=>{await changePassword('CurrentPassword2026!','ReplacementPassword2026!');});
  expect(result.current.status).toBe('authenticated');expect(result.current.account).toEqual(next);
  expect(fetchMock.mock.calls[3][0]).toBe('/api/v1/auth/csrf');
  expect(fetchMock.mock.calls[4][0]).toBe('/api/v1/auth/password/change');
  expect(JSON.parse(String(fetchMock.mock.calls[4][1]?.body))).toEqual({currentPassword:'CurrentPassword2026!',newPassword:'ReplacementPassword2026!'});
  expect((fetchMock.mock.calls[4][1]?.headers as Record<string,string>).Authorization).toBe('Bearer access-token');
  expect((fetchMock.mock.calls[5][1]?.headers as Record<string,string>).Authorization).toBe('Bearer replacement-access-token');
 });

 it('preserves the current authenticated session when the current password is rejected',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock,account('CUSTOMER',['CUSTOMER'],null));
  await signIn('actor@example.test','safe-test-password');
  fetchMock.mockResolvedValueOnce(response({token:'csrf-password'})).mockResolvedValueOnce(response({detail:'Current password is incorrect'},400));
  const {result}=renderHook(()=>useSession());
  await act(async()=>{await expect(changePassword('wrong-password','ReplacementPassword2026!')).rejects.toThrow('Current password is incorrect');});
  expect(result.current.status).toBe('authenticated');expect(result.current.account?.actorType).toBe('CUSTOMER');
 });

 it('uses one refresh-derived snapshot for all permission consumers without another fetch',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  expect(result.current.account?.permissions).toEqual(['POS_VIEW']);
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/auth/me')).toHaveLength(1);
 });

 it('revalidates vendor grants through /auth/me without a new sign-in',async()=>{
  const fetchMock=vi.mocked(fetch);
  loginSequence(fetchMock,account('VENDOR',['POS_VIEW','PRODUCT_VIEW']));
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  fetchMock.mockResolvedValueOnce(authMe(account('VENDOR',['PRODUCT_VIEW'])));
  await act(async()=>{refreshVendorEntitlements();});
  await waitFor(()=>expect(result.current.account?.permissions).toEqual(['PRODUCT_VIEW']));
  expect(result.current.status).toBe('authenticated');
  expect(fetchMock.mock.calls.map(([url])=>url)).toEqual([
   '/api/v1/auth/csrf','/api/v1/auth/login','/api/v1/auth/me','/api/v1/auth/me'
  ]);
 });
 it('fails closed while initial restore is pending and on a failed refresh',async()=>{
  const fetchMock=vi.mocked(fetch);
  let release:(value:Response)=>void=()=>{};
  let signalRefreshStarted!:()=>void;
  const refreshStarted=new Promise<void>(resolve=>{signalRefreshStarted=resolve;});
  fetchMock.mockResolvedValueOnce(response({token:'csrf-refresh'}))
   .mockImplementationOnce(()=>new Promise<Response>(resolve=>{release=resolve;signalRefreshStarted();}));
  const {result}=renderHook(()=>useSession());
  let pending!:Promise<boolean>;
  act(()=>{pending=restoreSession();});
  await refreshStarted;
  expect(result.current.loading).toBe(true);
  expect(result.current.account).toBeNull();
  release(response({detail:'expired'},401));
  await act(async()=>{await pending;});
  expect(result.current.status).toBe('anonymous');
  expect(result.current.account).toBeNull();
 });

 it('replaces all grants after a 403 without replaying the rejected mutation',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock,account('VENDOR',['POS_VIEW','POS_SALE_CREATE']));
  fetchMock.mockResolvedValueOnce(response({detail:'Forbidden'},403))
   .mockResolvedValueOnce(response({token:'csrf-refresh'}))
   .mockResolvedValueOnce(response({accessToken:'refreshed-token',account:account('VENDOR',['POS_VIEW'])}))
   .mockResolvedValueOnce(authMe(account('VENDOR',['POS_VIEW'])));
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  const denied=await authenticatedFetch('/api/v1/vendor/pos/sales',{method:'POST',body:'{}'});
  expect(denied.status).toBe(403);
  await waitFor(()=>expect(result.current.account?.permissions).toEqual(['POS_VIEW']));
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/vendor/pos/sales')).toHaveLength(1);
 });

 it('preserves an unchanged workspace while reconciling a scoped POS setup denial', async () => {
  const fetchMock = vi.mocked(fetch);
  loginSequence(fetchMock);
  const problem = { code: 'POS_REGISTER_ASSIGNMENT_REQUIRED' };
  const denial = response(problem, 403);
  denial.clone = () => response(problem, 403);
  fetchMock.mockResolvedValueOnce(denial).mockResolvedValueOnce(authMe());
  await signIn('actor@example.test','safe-test-password');
  const { result } = renderHook(() => useSession());
  const before = result.current;
  const rejected = await authenticatedFetch('/api/v1/vendor/pos/registers?page=0');
  expect(rejected.status).toBe(403);
  expect(await rejected.json()).toEqual(problem);
  expect(result.current).toBe(before);
  expect(fetchMock.mock.calls.map(([url]) => url).slice(-2))
   .toEqual(['/api/v1/vendor/pos/registers?page=0', '/api/v1/auth/me']);
 });

 it('clears protected permissions when the 403-triggered refresh fails',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  fetchMock.mockResolvedValueOnce(response({detail:'Forbidden'},403))
   .mockResolvedValueOnce(response({token:'csrf-refresh'}))
   .mockResolvedValueOnce(response({detail:'session expired'},401));
  await signIn('actor@example.test','safe-test-password');
  const {result}=renderHook(()=>useSession());
  await authenticatedFetch('/api/v1/vendor/pos/sales',{method:'POST',body:'{}'});
  await waitFor(()=>expect(result.current.account).toBeNull());
  expect(result.current.status).toBe('anonymous');
 });

 it('clears all grants when every role has been removed',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-refresh'}))
   .mockResolvedValueOnce(response({accessToken:'refreshed-token',account:account('VENDOR',[])}))
   .mockResolvedValueOnce(authMe(account('VENDOR',[])));
  await signIn('actor@example.test','safe-test-password');
  await restoreSession();
  const {result}=renderHook(()=>useSession());
  expect(result.current.account?.permissions).toEqual([]);
 });

 it('rejects a vendor snapshot after membership is disabled or tenant is suspended',async()=>{
  for(const status of [403,401]){
   const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
   fetchMock.mockResolvedValueOnce(response({token:'csrf-refresh'}))
    .mockResolvedValueOnce(response({detail:'membership inactive'},status));
   await signIn('actor@example.test','safe-test-password');
   await restoreSession();
   expect(useSessionSnapshot()).toBeNull();
   vi.unstubAllGlobals();vi.stubGlobal('fetch',vi.fn());
  }
 });

 it('replaces the complete Customer snapshot with Vendor context and never mixes grants',async()=>{
  const fetchMock=vi.mocked(fetch);
  const customer={...account('CUSTOMER',['CUSTOMER'],null),availableActorTypes:['CUSTOMER','VENDOR'] as ActorType[]};
  const vendor={...account('VENDOR',['PRODUCT_VIEW'],8),availableActorTypes:['CUSTOMER','VENDOR'] as ActorType[]};
  loginSequence(fetchMock,customer);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-switch'}))
   .mockResolvedValueOnce(response({accessToken:'vendor-access-token',account:vendor}))
   .mockResolvedValueOnce(authMe(vendor));
  await signIn('actor@example.test','safe-test-password',false,undefined,'CUSTOMER');
  await switchActorContext('VENDOR');
  const {result}=renderHook(()=>useSession());
  expect(result.current.account?.actorType).toBe('VENDOR');
  expect(result.current.account?.tenantId).toBe(8);
  expect(result.current.account?.permissions).toEqual(['PRODUCT_VIEW']);
  expect(result.current.account?.permissions).not.toContain('CUSTOMER');
 });

 it('replaces Vendor context with Customer context and clears tenant scope',async()=>{
  const fetchMock=vi.mocked(fetch);
  const vendor={...account('VENDOR',['PRODUCT_VIEW'],8),availableActorTypes:['CUSTOMER','VENDOR'] as ActorType[]};
  const customer={...account('CUSTOMER',['CUSTOMER'],null),availableActorTypes:['CUSTOMER','VENDOR'] as ActorType[]};
  loginSequence(fetchMock,vendor);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-switch'}))
   .mockResolvedValueOnce(response({accessToken:'customer-access-token',account:customer}))
   .mockResolvedValueOnce(authMe(customer));
  await signIn('actor@example.test','safe-test-password');
  await switchActorContext('CUSTOMER');
  const {result}=renderHook(()=>useSession());
  expect(result.current.account?.actorType).toBe('CUSTOMER');
  expect(result.current.account?.tenantId).toBeNull();
  expect(result.current.account?.branchId).toBeNull();
  expect(result.current.account?.permissions).toEqual(['CUSTOMER']);
 });

 it('rejects mixed Platform/Vendor/Customer grants from /auth/me',async()=>{
  const fetchMock=vi.mocked(fetch);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-login'}))
   .mockResolvedValueOnce(response({accessToken:'access-token',account:account()}))
   .mockResolvedValueOnce(response({...account(),permissions:['POS_VIEW','PLATFORM_ANALYTICS_VIEW','CUSTOMER']}));
  await expect(signIn('actor@example.test','safe-test-password')).rejects.toThrow();
  expect(useSessionSnapshot()).toBeNull();
 });

 it('does not reuse an in-flight refresh from an earlier login generation',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  await signIn('actor@example.test','safe-test-password');

  let releaseOldRefresh:(value:Response)=>void=()=>{};
  let signalOldRefreshStarted!:()=>void;
  const oldRefreshStarted=new Promise<void>(resolve=>{signalOldRefreshStarted=resolve;});
  fetchMock.mockResolvedValueOnce(response({token:'csrf-old-refresh'}))
   .mockImplementationOnce(()=>new Promise<Response>(resolve=>{signalOldRefreshStarted();releaseOldRefresh=resolve;}));
  const oldRefresh=restoreSession();
  await oldRefreshStarted;

  const secondAccount={...account(),username:'second@example.test'};
  fetchMock.mockResolvedValueOnce(response({token:'csrf-second-login'}))
   .mockResolvedValueOnce(response({accessToken:'second-access-token',account:secondAccount}))
   .mockResolvedValueOnce(authMe(secondAccount));
  const secondLogin=signIn('second@example.test','another-safe-password');
  await Promise.resolve();
  // The new login must not race the cookie rotation started by the old refresh.
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/auth/csrf')).toHaveLength(2);
  releaseOldRefresh(response({accessToken:'stale-refresh-token',account:account()}));
  await expect(oldRefresh).resolves.toBe(false);
  await secondLogin;

  fetchMock.mockResolvedValueOnce(response({token:'csrf-current-refresh'}))
   .mockResolvedValueOnce(response({accessToken:'current-refresh-token',account:secondAccount}))
   .mockResolvedValueOnce(authMe(secondAccount));
  const currentRefresh=restoreSession();
  expect(currentRefresh).not.toBe(oldRefresh);
  await expect(currentRefresh).resolves.toBe(true);
  expect(useSessionSnapshot()?.username).toBe('second@example.test');
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/auth/me')).toHaveLength(3);
 });

 it('rejects incomplete /auth/me records instead of inferring missing actor scope',async()=>{
  const fetchMock=vi.mocked(fetch);
  const {membershipId:omittedMembership,...incomplete}=account('CUSTOMER',['CUSTOMER'],null);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-login'}))
   .mockResolvedValueOnce(response({accessToken:'access-token',account:account('CUSTOMER',['CUSTOMER'],null)}))
   .mockResolvedValueOnce(response(incomplete));
  await expect(signIn('actor@example.test','safe-test-password',false,undefined,'CUSTOMER')).rejects.toThrow();
  expect(useSessionSnapshot()).toBeNull();
 });

 it('clears the canonical snapshot on logout before a different actor signs in',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-logout'}))
   .mockResolvedValueOnce(response({loggedOut:true}));
  await signIn('actor@example.test','safe-test-password');
  await signOut();
  expect(useSessionSnapshot()).toBeNull();

  const nextActor={...account('CUSTOMER',['CUSTOMER'],null),username:'next-customer@example.test'};
  fetchMock.mockResolvedValueOnce(response({token:'csrf-next-login'}))
   .mockResolvedValueOnce(response({accessToken:'customer-access-token',account:nextActor}))
   .mockResolvedValueOnce(authMe(nextActor));
  await signIn('next-customer@example.test','another-safe-password',false,undefined,'CUSTOMER');
  const active=useSessionSnapshot();
  expect(active?.username).toBe('next-customer@example.test');
  expect(active?.actorType).toBe('CUSTOMER');
  expect(active?.permissions).toEqual(['CUSTOMER']);
 });

 it.each([
  ['CUSTOMER','/customer/dashboard?tab=orders'],
  ['VENDOR','/vendor/pos'],
  ['PLATFORM','/platform/subscriptions#history']
 ] as const)('returns %s to the public portal with no bearer',async(actor,path)=>{
  const fetchMock=vi.mocked(fetch);
  loginSequence(fetchMock,account(actor,actor==='PLATFORM'?['PLATFORM_ANALYTICS_VIEW']:actor==='CUSTOMER'?['CUSTOMER']:['POS_VIEW']));
  await signIn('actor@example.test','safe-test-password');
  window.history.replaceState({},'',path);
  fetchMock.mockResolvedValueOnce(response({token:'csrf-logout'}))
   .mockResolvedValueOnce(response({loggedOut:true}));
  await signOut();
  expect(window.location.pathname+window.location.search+window.location.hash).toBe('/');
  expect(useSessionSnapshot()).toBeNull();
  expect(fetchMock.mock.calls.at(-1)?.[1]?.headers).not.toHaveProperty('Authorization');
  fetchMock.mockResolvedValueOnce(response({},401));
  await authenticatedFetch('/api/v1/auth/me');
  expect(fetchMock.mock.calls.at(-1)?.[1]?.headers).not.toHaveProperty('Authorization');
  expect(fetchMock.mock.calls.at(-1)?.[0]).toBe('/api/v1/auth/me');
 });

 it('clears local access when revoke fails and returns to the public portal after retry',async()=>{
  const fetchMock=vi.mocked(fetch);
  loginSequence(fetchMock);
  await signIn('actor@example.test','safe-test-password');
  window.history.replaceState({},'','/vendor/pos');
  fetchMock.mockResolvedValueOnce(response({token:'csrf-logout'}))
   .mockResolvedValueOnce(response({},503));
  await signOut();
  expect(useSessionSnapshot()).toBeNull();
  expect(window.location.pathname).toBe('/vendor/pos');
  const {result}=renderHook(()=>useSession());
  expect(result.current.error?.message).toContain('Sign-out was not confirmed');
  fetchMock.mockResolvedValueOnce(response({token:'csrf-retry'}))
   .mockResolvedValueOnce(response({loggedOut:true}));
  await act(async()=>{await signOut();});
  expect(result.current.error).toBeNull();
  expect(window.location.pathname).toBe('/');
 });

 it('waits for pending refresh cookie rotation before logout',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  await signIn('actor@example.test','safe-test-password');

  let releaseRefresh:(value:Response)=>void=()=>{};
  let signalRefreshStarted!:()=>void;
  const refreshStarted=new Promise<void>(resolve=>{signalRefreshStarted=resolve;});
  fetchMock.mockResolvedValueOnce(response({token:'csrf-pending-refresh'}))
   .mockImplementationOnce(()=>new Promise<Response>(resolve=>{signalRefreshStarted();releaseRefresh=resolve;}));
  const pendingRefresh=restoreSession();
  await refreshStarted;

  fetchMock.mockResolvedValueOnce(response({token:'csrf-logout'}))
   .mockResolvedValueOnce(response({loggedOut:true}));
  const logout=signOut();
  await Promise.resolve();
  // /logout must wait until the pending refresh has returned and rotated its cookie.
  expect(fetchMock.mock.calls.filter(([url])=>url==='/api/v1/auth/csrf')).toHaveLength(2);
  releaseRefresh(response({accessToken:'rotated-refresh-token',account:account()}));
  await expect(pendingRefresh).resolves.toBe(false);
  await logout;
  expect(fetchMock.mock.calls.at(-1)?.[0]).toBe('/api/v1/auth/logout');
  expect(useSessionSnapshot()).toBeNull();
 });

 it('does not store access or refresh tokens in localStorage',async()=>{
  const fetchMock=vi.mocked(fetch);loginSequence(fetchMock);
  await signIn('actor@example.test','safe-test-password');
  expect(localStorage.length).toBe(0);
 });
});

function useSessionSnapshot(){
 // The external store is exposed through the same hook used by all UI consumers.
 const {result,unmount}=renderHook(()=>useSession());
 const accountSnapshot=result.current.account;
 unmount();
 return accountSnapshot;
}
