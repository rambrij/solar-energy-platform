import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import { marketplaceApi } from './marketplaceApi';
import SessionControls from './SessionControls';
import {useSession,signOut,switchActorContext} from './session';

vi.mock('./session',()=>({useSession:vi.fn(),signOut:vi.fn(),switchActorContext:vi.fn()}));
vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));
vi.mock('./LoginPanel',()=>({default:()=>null}));
afterEach(()=>{cleanup();vi.resetAllMocks();window.history.replaceState({},'','/');});

it('offers Customer/Vendor switching only when both contexts were server-resolved',async()=>{
 window.history.replaceState({},'','/');
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{
  username:'dual@example.test',tenantId:55,branchId:8,membershipId:'55:dual@example.test',permissions:['PRODUCT_VIEW'],actorType:'VENDOR',
  availableActorTypes:['CUSTOMER','VENDOR']
 },error:null});
 vi.mocked(switchActorContext).mockResolvedValue({
  username:'dual@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',
  availableActorTypes:['CUSTOMER','VENDOR']
 });
 render(<SessionControls/>);
 expect(screen.getByLabelText('Active actor context').textContent).toContain('Vendor');
 expect(screen.getByRole('link',{name:'Open vendor workspace'}).getAttribute('href')).toBe('/vendor/pos/categories');
 fireEvent.click(screen.getByRole('button',{name:'Switch to Customer workspace'}));
 await waitFor(()=>expect(window.location.pathname).toBe('/customer/dashboard'));
 expect(switchActorContext).toHaveBeenCalledWith('CUSTOMER');
});

it('does not offer a workspace switch to Platform or single-context identities',()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{
  username:'platform@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['PLATFORM_SUPPORT_ACCESS'],actorType:'PLATFORM',
  availableActorTypes:['PLATFORM']
 },error:null});
 const view=render(<SessionControls/>);
 expect(screen.queryByRole('button',{name:/Switch to/})).toBeNull();
 view.rerender(<SessionControls/>);
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{
  username:'buyer@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',
  availableActorTypes:['CUSTOMER']
 },error:null});
 view.rerender(<SessionControls/>);
 expect(screen.queryByRole('button',{name:/Switch to/})).toBeNull();
});

it('uses a recognized vendor route when the switched membership has no navigation grants',async()=>{
 window.history.replaceState({},'','/');
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{
  username:'dual@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',
  availableActorTypes:['CUSTOMER','VENDOR']
 },error:null});
 vi.mocked(switchActorContext).mockResolvedValue({
  username:'dual@example.test',tenantId:55,branchId:null,membershipId:'55:dual@example.test',permissions:[],actorType:'VENDOR',
  availableActorTypes:['CUSTOMER','VENDOR']
 });
 render(<SessionControls/>);
 fireEvent.click(screen.getByRole('button',{name:'Switch to Vendor workspace'}));
 await waitFor(()=>expect(window.location.pathname).toBe('/vendor/pos'));
 expect(switchActorContext).toHaveBeenCalledWith('VENDOR');
});

it.each([{ displayName: ' Asha Rao ', greeting: 'Hi, Asha Rao · Customer' }, { displayName: ' ', greeting: 'Hi, Customer' }])(
 'uses the customer profile name or uses a generic greeting', async ({displayName,greeting})=>{
  vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{
   username:'buyer@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',
   availableActorTypes:['CUSTOMER']
  },error:null});
  vi.mocked(marketplaceApi).mockResolvedValue({displayName});
  render(<SessionControls greetCustomer/>);
  await waitFor(()=>expect(screen.getByLabelText('Active actor context').textContent).toBe(greeting));
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/profile');
 });

it('labels the anonymous header action as Vendor sign in in the POS workspace',()=>{
 vi.mocked(useSession).mockReturnValue({status:'anonymous',loading:false,refreshing:false,account:null,error:null});
 render(<SessionControls loginAudience="vendor"/>);
 expect(screen.getByRole('button',{name:'Sign in'})).toBeTruthy();
 expect(screen.queryByRole('button',{name:'Sign in / Register'})).toBeNull();
});
