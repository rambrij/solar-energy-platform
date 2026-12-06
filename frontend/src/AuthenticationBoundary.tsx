import {Fragment,useEffect,type ReactNode} from 'react';
import {useSession,restoreSession,refreshVendorEntitlements} from './session';
import LoginPanel from './LoginPanel';
import Shell from './Shell';

export function SessionBootstrap({children}:{children:ReactNode}){
 useEffect(()=>{
  void restoreSession();
  const recheck=()=>{
   if(document.visibilityState==='visible')refreshVendorEntitlements();
  };
  const timer=window.setInterval(recheck,5_000);
  document.addEventListener('visibilitychange',recheck);
  window.addEventListener('focus',recheck);
  return ()=>{
   window.clearInterval(timer);
   document.removeEventListener('visibilitychange',recheck);
   window.removeEventListener('focus',recheck);
  };
 },[]);
 return children;
}

export default function AuthenticationBoundary({permission,mode,children}:{permission?:string;mode:'online'|'pos';children:ReactNode}){
 const session=useSession();
 if(session.loading)return <Shell mode={mode}><p role="status">Restoring your secure session…</p></Shell>;
 if(session.status==='error')return <Shell mode={mode}><p role="alert">Your secure session could not be verified. Protected workspace access is unavailable. Reload or sign in again.</p></Shell>;
 // The POS Shell owns the staff sign-in action in its header. Do not mount a
 // second vendor LoginPanel inside the anonymous POS prompt.
 if(!session.account)return mode==='pos'
  ? <Shell mode={mode}>{null}</Shell>
  : <Shell mode={mode}><LoginPanel audience="customer"/></Shell>;
 const wrongActor=mode==='pos'
  ?session.account.actorType!=='VENDOR'||session.account.tenantId===null||!session.account.membershipId
  :permission==='CUSTOMER'&&session.account.actorType!=='CUSTOMER';
 // Let the POS Shell explain the required Vendor actor context without mounting
 // the protected POS application for Customer or Platform identities.
 if(wrongActor&&mode==='pos')return <Shell mode={mode}>{null}</Shell>;
 if(wrongActor||(permission&&!session.account.permissions.includes(permission)))return <Shell mode={mode}><p role="alert">Your account does not have access to this workspace. Choose an authorized account using the sign-in menu.</p></Shell>;
 const actorKey=[session.account.username,session.account.actorType,session.account.tenantId??'none',session.account.branchId??'none',session.account.membershipId??'none'].join(':');
 const grantKey=session.account.actorType==='VENDOR'
  ?[...session.account.permissions].sort().join(',')
  :'';
 return <Fragment key={actorKey+'|'+grantKey}>{children}</Fragment>;
}
