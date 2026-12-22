import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import CustomerProfile from './CustomerProfile';
import {marketplaceApi} from './marketplaceApi';
import {changePassword} from './session';
vi.mock('./marketplaceApi',async original=>({...await original<typeof import('./marketplaceApi')>(),marketplaceApi:vi.fn()}));
vi.mock('./session',async original=>({...await original<typeof import('./session')>(),changePassword:vi.fn()}));
afterEach(()=>{cleanup();vi.resetAllMocks();});
it('loads the global profile and saves only the editable display name',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValueOnce({id:42,email:'buyer@example.test',displayName:'Solar Buyer'}).mockResolvedValueOnce({id:42,email:'buyer@example.test',displayName:'New name'});
 render(<CustomerProfile/>);
 const name=await screen.findByLabelText('Display name');expect((screen.getByLabelText('Email address') as HTMLInputElement).readOnly).toBe(true);
 fireEvent.change(name,{target:{value:'New name'}});fireEvent.click(screen.getByText('Save profile'));
 await waitFor(()=>expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/customer/profile','PUT',{displayName:'New name'}));
 await screen.findByText('Profile updated.');
});
it('does not send a mutation when profile loading fails',async()=>{
 vi.mocked(marketplaceApi).mockRejectedValue(new Error('forbidden'));
 render(<CustomerProfile/>);await screen.findByRole('alert');
 expect(marketplaceApi).toHaveBeenCalledTimes(1);
});

it('requires confirmation before revoking other sessions and keeps the current device signed in',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValueOnce({id:42,email:'buyer@example.test',displayName:'Solar Buyer'}).mockResolvedValueOnce({revoked:true});
 render(<CustomerProfile/>);await screen.findByLabelText('Display name');
 const trigger=screen.getByRole('button',{name:'Sign out other devices'});
 trigger.focus();fireEvent.click(trigger);
 const dialog=screen.getByRole('dialog',{name:'Sign out other sessions?'});
 expect(document.activeElement).toBe(screen.getByRole('button',{name:'Keep other sessions'}));
 expect(dialog.textContent).toContain('current device remains active');
 expect(marketplaceApi).toHaveBeenCalledTimes(1);
 fireEvent(dialog,new Event('cancel',{cancelable:true}));
 expect(screen.queryByRole('dialog')).toBeNull();
 expect(document.activeElement).toBe(trigger);
 expect(marketplaceApi).toHaveBeenCalledTimes(1);
 fireEvent.click(screen.getByText('Sign out other devices'));fireEvent.click(screen.getByText('Confirm sign out'));
 await waitFor(()=>expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/auth/sessions/revoke-others','POST',{}));
 await screen.findByText('Other active sessions were signed out. This device remains signed in.');
});

it('changes the global account password only after matching confirmation and keeps the device signed in',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValueOnce({id:42,email:'buyer@example.test',displayName:'Solar Buyer'});
 vi.mocked(changePassword).mockResolvedValueOnce({username:'buyer@example.test',tenantId:null,branchId:null,membershipId:null,permissions:['CUSTOMER'],actorType:'CUSTOMER',availableActorTypes:['CUSTOMER']});
 render(<CustomerProfile/>);await screen.findByLabelText('Display name');
 fireEvent.change(screen.getByLabelText('Current password'),{target:{value:'CurrentPassword2026!'}});
 fireEvent.change(screen.getByLabelText('New password'),{target:{value:'ReplacementPassword2026!'}});
 fireEvent.change(screen.getByLabelText('Confirm new password'),{target:{value:'ReplacementPassword2026!'}});
 fireEvent.click(screen.getByRole('button',{name:'Update password'}));
 await waitFor(()=>expect(changePassword).toHaveBeenCalledWith('CurrentPassword2026!','ReplacementPassword2026!'));
 await screen.findByText('Password updated. Other active sessions were signed out.');
});

it('rejects a mismatched password confirmation before making an auth request',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValueOnce({id:42,email:'buyer@example.test',displayName:'Solar Buyer'});
 render(<CustomerProfile/>);await screen.findByLabelText('Display name');
 fireEvent.change(screen.getByLabelText('Current password'),{target:{value:'CurrentPassword2026!'}});
 fireEvent.change(screen.getByLabelText('New password'),{target:{value:'ReplacementPassword2026!'}});
 fireEvent.change(screen.getByLabelText('Confirm new password'),{target:{value:'DifferentPassword2026!'}});
 fireEvent.click(screen.getByRole('button',{name:'Update password'}));
 await screen.findByText('The new password and confirmation do not match.');
 expect(changePassword).not.toHaveBeenCalled();
});
