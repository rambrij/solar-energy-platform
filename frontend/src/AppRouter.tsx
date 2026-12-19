import App from './App';
import AuthenticationBoundary, { SessionBootstrap } from './AuthenticationBoundary';
import CustomerAssociation from './CustomerAssociation';
import GuestReceiptAccess from './GuestReceiptAccess';
import CustomerEmailVerification from './CustomerEmailVerification';
import Marketplace from './Marketplace';
import PlatformBoundary from './PlatformBoundary';
import VendorInvitationAcceptance from './VendorInvitationAcceptance';
import WorkspaceErrorBoundary from './WorkspaceErrorBoundary';
import { marketplacePublicPages, normalizedPathname, requestNoticeDestination } from './navigation';
import { useLocationSearch, usePathname } from './RouteOutlet';
import {signOut,useSession} from './session';

export default function AppRouter() {
  const path = normalizedPathname(usePathname());
  const search=useLocationSearch();
  const session=useSession();

  // This one-shot public flow manages its own CSRF token.
  if (path === '/verify-email') return <WorkspaceErrorBoundary><CustomerEmailVerification /></WorkspaceErrorBoundary>;

  if (path === '/guest-receipt') return <WorkspaceErrorBoundary><GuestReceiptAccess /></WorkspaceErrorBoundary>;

  let content;
  if (path === '/platform' || path.startsWith('/platform/')) content = <PlatformBoundary />;
  else if (path === '/vendor/invitation') content = <VendorInvitationAcceptance />;
  else if (path.startsWith('/vendor/')) content = <AuthenticationBoundary mode="pos"><App /></AuthenticationBoundary>;
  else if (path === '/customer/associate') content = <AuthenticationBoundary permission="CUSTOMER" mode="online"><CustomerAssociation /></AuthenticationBoundary>;
  else if (path.startsWith('/customer/') && requestNoticeDestination(path,search)) content = <AuthenticationBoundary permission="CUSTOMER" mode="online"><Marketplace /></AuthenticationBoundary>;
  else if (path === '/' || path === '/shop'
    || marketplacePublicPages.some(guide => guide.path === path) || path.startsWith('/vendors/')
    || path === '/customer' || path.startsWith('/customer/')) content = <Marketplace />;
  else content = <main><h1>Page not found</h1><a href="/">Return home</a></main>;

  return <SessionBootstrap><WorkspaceErrorBoundary>
    {session.status==='anonymous'&&session.error?<main role="alert">
      <p>{session.error.message}</p>
      <button type="button" onClick={()=>void signOut()}>Retry sign out</button>
    </main>:content}
  </WorkspaceErrorBoundary></SessionBootstrap>;
}
