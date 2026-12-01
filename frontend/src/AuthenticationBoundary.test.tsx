import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {useState} from 'react';
import {afterEach,expect,it,vi} from 'vitest';
import AuthenticationBoundary from './AuthenticationBoundary';
import {useSession} from './session';

vi.mock('./session',()=>({useSession:vi.fn(),restoreSession:vi.fn()}));
const session=(account:any,status:'loading'|'authenticated'|'anonymous'|'error'='authenticated',error:Error|null=null)=>({status,loading:status==='loading',refreshing:false,account,error});
vi.mock('./Shell',()=>({default:({children,mode}:{children:import('react').ReactNode;mode:'online'|'pos'})=><div data-testid="workspace-shell" data-mode={mode}>{children}</div>}));
afterEach(()=>{cleanup();vi.resetAllMocks();});

it('routes anonymous Vendor POS visitors to the single contextual sign-in action',()=>{
 vi.mocked(useSession).mockReturnValue(session(null,'anonymous'));
 render(<AuthenticationBoundary permission="POS_VIEW" mode="pos"><p>Billing workflow</p></AuthenticationBoundary>);
 expect(screen.getByTestId('workspace-shell').getAttribute('data-mode')).toBe('pos');
 expect(screen.queryByRole('form',{name:'Vendor sign in'})).toBeNull();
 expect(screen.queryByText('Billing workflow')).toBeNull();
});

it('does not mount protected work before a secure session is restored',()=>{
 vi.mocked(useSession).mockReturnValue(session(null,'loading'));
 render(<AuthenticationBoundary permission="POS_VIEW" mode="pos"><p>Billing workflow</p></AuthenticationBoundary>);
 expect(screen.queryByText('Billing workflow')).toBeNull();
});

it('delegates a non-Vendor POS actor to workspace guidance without mounting protected POS content',()=>{
 vi.mocked(useSession).mockReturnValue(session({
  username:'buyer',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',availableActorTypes:['CUSTOMER','VENDOR']
 }));
 render(<AuthenticationBoundary permission="POS_VIEW" mode="pos"><p>Billing workflow</p></AuthenticationBoundary>);
 expect(screen.getByTestId('workspace-shell').getAttribute('data-mode')).toBe('pos');
 expect(screen.queryByRole('alert')).toBeNull();
 expect(screen.queryByText('Billing workflow')).toBeNull();
});

it('clears page-local state when the active tenant context changes',()=>{
 vi.mocked(useSession).mockReturnValue(session({
  username:'staff',tenantId:55,branchId:7,membershipId:'55:staff',permissions:['PRODUCT_VIEW'],actorType:'VENDOR',availableActorTypes:['VENDOR']
 }));
 const view=render(<AuthenticationBoundary permission="PRODUCT_VIEW" mode="pos"><ActorScopedState/></AuthenticationBoundary>);
 fireEvent.click(screen.getByRole('button',{name:'1'}));
 expect(screen.getByText('2')).toBeTruthy();
 vi.mocked(useSession).mockReturnValue(session({
  username:'staff',tenantId:56,branchId:8,membershipId:'56:staff',permissions:['PRODUCT_VIEW'],actorType:'VENDOR',availableActorTypes:['VENDOR']
 }));
 view.rerender(<AuthenticationBoundary permission="PRODUCT_VIEW" mode="pos"><ActorScopedState/></AuthenticationBoundary>);
 expect(screen.getByText('1')).toBeTruthy();
});


it('fails closed when the canonical session snapshot is in an error state',()=>{
 vi.mocked(useSession).mockReturnValue(session(null,'error',new Error('The active actor context could not be verified.')));
 render(<AuthenticationBoundary permission="POS_VIEW" mode="pos"><p>Protected POS content</p></AuthenticationBoundary>);
 expect(screen.getByRole('alert').textContent).toContain('could not be verified');
 expect(screen.queryByText('Protected POS content')).toBeNull();
});

function ActorScopedState(){
 const [count,setCount]=useState(1);
 return <button onClick={()=>setCount(x=>x+1)}>{count}</button>;
}
