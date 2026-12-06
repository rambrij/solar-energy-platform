import {useEffect,useState} from 'react';
import {useSession,signOut,switchActorContext,type ActorType} from './session';
import { marketplaceApi } from './marketplaceApi';
import LoginPanel from './LoginPanel';
import { navigationItems, navigateTo, requestNoticeDestination } from './navigation';
import { usePathname } from './RouteOutlet';
import { hasNavigationPermission } from './usePermissions';

function vendorWorkspacePath(permissions: string[]) {
 // Always return a route handled by AppRouter, even when the active vendor
 // membership has no workspace navigation grants. Shell will show its
 // permission boundary instead of sending the user to an unknown /vendor URL.
 return navigationItems('pos').find(item => hasNavigationPermission(item.id, permissions))?.path ?? '/vendor/pos';
}

export default function SessionControls({ greetCustomer = false, loginAudience = 'customer', customerDisplayName }: { greetCustomer?: boolean; loginAudience?: 'vendor'|'customer'; customerDisplayName?: string | null }){
 const {account}=useSession();
 const path=usePathname();
 const noticeDestination=requestNoticeDestination(path,window.location.search);
 const [open,setOpen]=useState(()=>Boolean(noticeDestination)),[busy,setBusy]=useState(false),[error,setError]=useState('');
 const customerUsername=greetCustomer&&account?.actorType==='CUSTOMER'&&account.permissions.includes('CUSTOMER')?account.username:undefined;
 const [customerName,setCustomerName]=useState<{username:string; name:string}>();
 useEffect(()=>{
  if (!customerUsername) {setCustomerName(undefined);return;}
  let active=true;
  marketplaceApi('/api/v1/customer/profile').then((profile:{displayName?:string|null})=>{
   if (active) setCustomerName({username:customerUsername,name:profile?.displayName?.trim()??''});
  }).catch(()=>{if (active) setCustomerName(undefined);});
  return ()=>{active=false;};
 },[customerUsername]);
 const availableActors=account?.availableActorTypes??[];
 const hasDualContext=availableActors.includes('CUSTOMER')&&availableActors.includes('VENDOR');
 const nextActor:Exclude<ActorType,'PLATFORM'>|null=hasDualContext?(account?.actorType==='CUSTOMER'?'VENDOR':account?.actorType==='VENDOR'?'CUSTOMER':null):null;
 const nextLabel=nextActor==='CUSTOMER'?'Customer workspace':'Vendor workspace';
 const vendorPath=account?.actorType==='VENDOR'&&path!=='/vendor'&&!path.startsWith('/vendor/')?vendorWorkspacePath(account.permissions):undefined;
 const showCustomerGreeting=greetCustomer&&account?.actorType==='CUSTOMER';
 const savedName=customerDisplayName===undefined
  ? customerName?.username===customerUsername ? customerName?.name : undefined
  : customerDisplayName?.trim();
 const actorLabel=account?.actorType==='CUSTOMER'?'Customer':account?.actorType==='VENDOR'?'Vendor':'Platform';
 const identityLabel=showCustomerGreeting
  ? savedName ? `Hi, ${savedName} · Customer` : 'Hi, Customer'
  : `${account?.username} · ${actorLabel}`;
 return <div className="session-controls">
  {account?<>
   <span aria-label="Active actor context">{identityLabel}</span>
   {vendorPath&&<a href={vendorPath}>Open vendor workspace</a>}
   {nextActor&&<button disabled={busy} onClick={async()=>{
    setBusy(true);setError('');
    try{
     const active=await switchActorContext(nextActor);
     const destinationMatches=active.actorType==='CUSTOMER'?noticeDestination?.startsWith('/customer/'):noticeDestination?.startsWith('/vendor/');
     navigateTo(destinationMatches&&noticeDestination?noticeDestination:active.actorType==='CUSTOMER'?'/customer/dashboard':vendorWorkspacePath(active.permissions));
    }catch(e){setError((e as Error).message||'Context switch was not completed.');}
    finally{setBusy(false);}
   }}>{busy?'Switching…':`Switch to ${nextLabel}`}</button>}
   <button disabled={busy} onClick={()=>void signOut()}>Sign out</button>
  </>:<>
   <button aria-expanded={open} onClick={()=>setOpen(value=>!value)}>{loginAudience==='vendor'?'Sign in':'Sign in / Register'}</button>
   {open&&<LoginPanel audience={loginAudience} onSignedIn={()=>setOpen(false)}/>}
  </>}
  {error&&<p role="alert">{error}</p>}
 </div>;
}
