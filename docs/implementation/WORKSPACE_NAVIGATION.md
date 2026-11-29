# Responsive workspace navigation

The frontend uses pathname-based workspace routing. Vendor routes are under `/vendor/...`, Customer routes under `/customer/...`, Platform routes under `/platform/...`, and public marketplace/storefront routes under `/`, `/shop` and `/vendors/...`. Navigation state follows the current pathname and browser history; section navigation does not rely on URL fragments or scrolling to switch screens.

The navigation model in `frontend/src/navigation.ts` defines the current POS and online destinations. It resolves the active route, maps navigation identifiers to canonical paths and filters visible items using server-resolved permissions. Navigation visibility is a user-interface aid only: backend authorization remains authoritative for every protected API and resource.

The Vendor workspace uses the existing POS shell and route outlet. Customer marketplace/account routes and Platform routes are handled by the application router and their respective authentication/authorization boundaries. Actor-context switching refreshes the server session and then navigates to a route belonging to the newly selected context. The Vendor fallback must always resolve to a registered `/vendor/...` route, including when a membership has no visible navigation grants.

Responsive navigation exposes a keyboard-operable mobile disclosure and retains desktop navigation at wider widths. Navigation must not trigger business mutations, clear active forms, discard carts or alter saved attempts. Existing screens and API contracts remain the source of business behavior.

## Review and tests

Run the frontend unit/component tests and production build. The `SessionControls` tests cover Customer/Vendor context switching, the no-navigation-permission Vendor fallback and the registered Vendor workspace route. Browser E2E runs in CI using `docker-compose.e2e.yml`; it supplements, but does not replace, unit tests and backend authorization checks.

Manual acceptance should verify direct pathname entry, browser Back/Forward, context switching in both directions, permission-filtered navigation, mobile keyboard use and preservation of in-progress business state. jsdom/component tests do not establish real-device or assistive-technology acceptance.
