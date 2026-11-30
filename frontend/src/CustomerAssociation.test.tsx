import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import CustomerAssociation from './CustomerAssociation';
import { marketplaceApi } from './marketplaceApi';

vi.mock('./marketplaceApi', () => ({ marketplaceApi: vi.fn() }));
vi.mock('./session', () => ({
  useSession: () => ({
    status: 'authenticated', loading: false, refreshing: false,
    account: {
      username: 'customer@test.local', tenantId: null, branchId: null, membershipId: null,
      permissions: ['CUSTOMER'], actorType: 'CUSTOMER', availableActorTypes: ['CUSTOMER'],
    },
    error: null,
  }),
  signOut: vi.fn(),
  switchActorContext: vi.fn(),
}));

const token = 'a'.repeat(43);
const profilePath = '/api/v1/customer/profile';
const previewPath = '/api/v1/customer/pos-association/preview';
const approvePath = '/api/v1/customer/pos-association/approve';
const linkedMessage = 'Purchase linked to your account. You can view it in your order history once paid.';

beforeEach(() => window.history.replaceState({}, '', '/customer/associate#' + token));
afterEach(() => {
  cleanup();
  window.history.replaceState({}, '', '/');
  vi.resetAllMocks();
});

it('requires explicit customer consent and does not search account identities', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === profilePath) return { displayName: 'Asha' };
    if (path === previewPath) return { vendorName: 'Vendor A', total: 110, status: 'AWAITING_CUSTOMER_CONSENT' };
    if (path === approvePath) return { vendorName: 'Vendor A', total: 110, status: 'ASSOCIATED' };
    throw new Error('Unexpected request: ' + path);
  });

  render(<CustomerAssociation />);
  fireEvent.click(await screen.findByRole('button', { name: 'Review purchase' }));
  await screen.findByRole('heading', { name: 'Vendor A' });
  const approve = screen.getByRole<HTMLButtonElement>('button', { name: 'Approve account association' });
  expect(approve.disabled).toBe(true);
  expect(marketplaceApi).toHaveBeenCalledWith(previewPath, 'POST', { token });
  expect(marketplaceApi).toHaveBeenCalledWith(profilePath);
  expect(marketplaceApi).toHaveBeenCalledTimes(2);

  fireEvent.click(screen.getByLabelText('I consent to linking this purchase and creating my relationship with this vendor.'));
  fireEvent.click(approve);
  await screen.findByText(linkedMessage);
  expect(marketplaceApi).toHaveBeenLastCalledWith(approvePath, 'POST', { token, consent: true });
  expect(marketplaceApi).toHaveBeenCalledTimes(3);
});

it('expired or unauthorized link does not claim an association', async () => {
  vi.mocked(marketplaceApi).mockImplementation(async path => {
    if (path === profilePath) return { displayName: 'Asha' };
    throw new Error('Unavailable');
  });

  render(<CustomerAssociation />);
  fireEvent.click(await screen.findByRole('button', { name: 'Review purchase' }));
  await screen.findByRole('alert');
  expect(screen.queryByText(linkedMessage)).toBeNull();
  expect(marketplaceApi).toHaveBeenLastCalledWith(previewPath, 'POST', { token });
});
