import { useSyncExternalStore, type ReactNode } from 'react';
import { resolveWorkspaceRoute, type WorkspaceMode } from './navigation';

function subscribeToLocation(listener: () => void) {
  window.addEventListener('popstate', listener);
  return () => window.removeEventListener('popstate', listener);
}

export function usePathname() {
  return useSyncExternalStore(subscribeToLocation, () => window.location.pathname);
}

function subscribeToWorkspaceRoute(listener: () => void) {
  const unsubscribe = subscribeToLocation(listener);
  window.addEventListener('hashchange', listener);
  return () => {
    unsubscribe();
    window.removeEventListener('hashchange', listener);
  };
}

export function useWorkspaceRoute(mode: WorkspaceMode) {
  return useSyncExternalStore(subscribeToWorkspaceRoute, () => resolveWorkspaceRoute(mode));
}

type Props = { id: string; mode: WorkspaceMode; children: ReactNode; aliases?: string[] };

export default function RouteOutlet({ id, mode, children, aliases = [] }: Props) {
  const route = useWorkspaceRoute(mode);
  return route === id || aliases.includes(route) ? <>{children}</> : null;
}
