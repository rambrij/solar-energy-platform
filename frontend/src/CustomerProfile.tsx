import {useEffect,useState} from 'react';
import ModalDialog from './ModalDialog';
import {marketplaceApi} from './marketplaceApi';
import {changePassword} from './session';

type Profile={id:number;displayName:string|null;email:string};
export default function CustomerProfile({onDisplayNameSaved}: {onDisplayNameSaved?: (name: string | null) => void}){
 const [profile,setProfile]=useState<Profile>(),[name,setName]=useState(''),[busy,setBusy]=useState(true),[saving,setSaving]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 async function load(){
  setBusy(true);setError('');
  try{const value:Profile=await marketplaceApi('/api/v1/customer/profile');setProfile(value);setName(value.displayName??'');}
  catch{setError('Your customer profile is unavailable. Check your customer session and retry.');}
  finally{setBusy(false);}
 }
 useEffect(()=>{void load();},[]);
 async function save(event:React.FormEvent){
  event.preventDefault();setSaving(true);setError('');setNotice('');
  try{const value:Profile=await marketplaceApi('/api/v1/customer/profile','PUT',{displayName:name.trim()||null});setProfile(value);setName(value.displayName??'');setNotice('Profile updated.');onDisplayNameSaved?.(value.displayName);}
  catch{setError('Profile update was not confirmed. Your previous profile values remain saved.');}
  finally{setSaving(false);}
 }
 return <section className="customer-profile">
  {busy&&<p role="status">Loading your profile…</p>}
  {error&&<p role="alert">{error}</p>}
  {notice&&<p role="status">{notice}</p>}
  {profile&&<form onSubmit={save}>
   <label>Email address<input type="email" value={profile.email} readOnly/></label>
   <label>Display name<input maxLength={120} value={name} disabled={saving} onChange={event=>setName(event.target.value)}/></label>
   <p>Your email is the global sign-in identity and cannot be changed here.</p>
   <button disabled={busy||saving}>{saving?'Saving…':'Save profile'}</button>
   <button type="button" className="secondary" disabled={busy||saving} onClick={()=>{setName(profile.displayName??'');setNotice('Changes discarded.');}}>Discard changes</button>
  </form>}
  <CustomerPasswordChange/>
  <CustomerSessionSecurity/>
 </section>;
}


function CustomerPasswordChange(){
 const [currentPassword,setCurrentPassword]=useState(''),[newPassword,setNewPassword]=useState(''),[confirmation,setConfirmation]=useState('');
 const [busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 async function submit(event:React.FormEvent){
  event.preventDefault();setError('');setNotice('');
  if(newPassword!==confirmation){setError('The new password and confirmation do not match.');return;}
  if(newPassword.length<12||newPassword.length>72){setError('Use a new password between 12 and 72 characters.');return;}
  setBusy(true);
  try{await changePassword(currentPassword,newPassword);setCurrentPassword('');setNewPassword('');setConfirmation('');setNotice('Password updated. Other active sessions were signed out.');}
  catch{setError('Password was not changed. Check your current password and try again.');}
  finally{setBusy(false);}
 }
 return <section aria-labelledby="customer-password-title" className="customer-password-change">
  <h2 id="customer-password-title">Change password</h2>
  <p>Changing your password signs out your other active sessions. This device remains signed in.</p>
  {notice&&<p role="status">{notice}</p>}{error&&<p role="alert">{error}</p>}
  <form onSubmit={submit}>
   <label>Current password<input type="password" autoComplete="current-password" required maxLength={72} value={currentPassword} disabled={busy} onChange={event=>setCurrentPassword(event.target.value)}/></label>
   <label>New password<input type="password" autoComplete="new-password" required minLength={12} maxLength={72} value={newPassword} disabled={busy} onChange={event=>setNewPassword(event.target.value)}/></label>
   <label>Confirm new password<input type="password" autoComplete="new-password" required minLength={12} maxLength={72} value={confirmation} disabled={busy} onChange={event=>setConfirmation(event.target.value)}/></label>
   <button disabled={busy||!currentPassword||!newPassword||!confirmation}>{busy?'Updating…':'Update password'}</button>
  </form>
 </section>;
}

function CustomerSessionSecurity(){
 const [confirm,setConfirm]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 async function revoke(){
  setBusy(true);setError('');setNotice('');
  try{await marketplaceApi('/api/v1/auth/sessions/revoke-others','POST',{});setConfirm(false);setNotice('Other active sessions were signed out. This device remains signed in.');}
  catch{setError('Other sessions could not be signed out. This device remains active; retry when connected.');}
  finally{setBusy(false);}
 }
 return <section aria-labelledby="customer-security-title" className="customer-security">
  <h2 id="customer-security-title">Account security</h2>
  <p>Sign out other active sessions for this global account. This device will remain signed in.</p>
  {notice&&<p role="status">{notice}</p>}
  <button type="button" className="secondary" disabled={busy} onClick={()=>{setError('');setNotice('');setConfirm(true);}}>Sign out other devices</button>
  {confirm&&<ModalDialog titleId="customer-revoke-title" descriptionId="customer-revoke-description" busy={busy} onDismiss={()=>setConfirm(false)}>
   <h3 id="customer-revoke-title">Sign out other sessions?</h3>
   <p id="customer-revoke-description">All other active sessions will be revoked. Your current device remains active.</p>
   {error&&<p role="alert">{error}</p>}
   <button type="button" className="secondary" disabled={busy} onClick={()=>setConfirm(false)}>Keep other sessions</button>
   <button type="button" disabled={busy} onClick={()=>void revoke()}>{busy?'Signing out…':'Confirm sign out'}</button>
  </ModalDialog>}
 </section>;
}
