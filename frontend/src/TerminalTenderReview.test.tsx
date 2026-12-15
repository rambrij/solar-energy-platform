import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import TerminalTenderReview from './TerminalTenderReview';
import {api} from './api';
vi.mock('./api',async original=>({...await original<typeof import('./api')>(),api:vi.fn()}));
afterEach(()=>{cleanup();vi.resetAllMocks();sessionStorage.clear();});
const tender={orderId:'order-1',attemptId:'attempt-1',method:'UPI',state:'UNKNOWN_RECONCILIATION_REQUIRED',amount:110,merchantAccount:'vendor-account',cashier:'cashier'};
async function select(){fireEvent.click(screen.getByText('Load unresolved terminal tenders'));fireEvent.click(await screen.findByText('Review tender order-1'));await screen.findByLabelText('Verified outcome');}
function evidence(){fireEvent.change(screen.getByLabelText('Verified outcome'),{target:{value:'CONFIRM'}});fireEvent.change(screen.getByLabelText('Provider / terminal result reference'),{target:{value:'bank-result-123'}});fireEvent.change(screen.getByLabelText('Independent evidence reference'),{target:{value:'proof-123'}});fireEvent.change(screen.getByLabelText('Verification reason'),{target:{value:'Checked full amount and vendor account'}});}
it('loads only on request and requires an explicit evidenced decision',async()=>{vi.mocked(api).mockImplementation(async path=>path.endsWith('awaiting-review')?[tender]:tender);render(<TerminalTenderReview onResolved={vi.fn()}/>);expect(api).not.toHaveBeenCalled();await select();expect((screen.getByText('Submit independent verification') as HTMLButtonElement).disabled).toBe(true);expect(screen.getByLabelText('Verified outcome').getAttribute('value')).toBeNull();});
it('sends independently checked evidence and only claims success after server confirmation',async()=>{const resolved=vi.fn();vi.mocked(api).mockImplementation(async(path,body)=>body?{...tender,state:'CONFIRMED'}:path.endsWith('awaiting-review')?[tender]:tender);render(<TerminalTenderReview onResolved={resolved}/>);await select();evidence();fireEvent.click(screen.getByText('Submit independent verification'));await screen.findByText(/CONFIRMED · Order order-1/);expect(api).toHaveBeenLastCalledWith('/payments/review/order-1',{attemptId:'attempt-1',decision:'CONFIRM',reference:'bank-result-123',evidence:'proof-123',reason:'Checked full amount and vendor account'});expect(resolved).toHaveBeenCalledOnce();expect(sessionStorage.getItem('pos-terminal-review-v1')).toBeNull();});
it('retains the exact decision through a lost response and retries without collecting again',async()=>{let attempts=0;vi.mocked(api).mockImplementation(async(path,body)=>{if(body){if(++attempts===1)throw Error('Lost response');return {...tender,state:'CONFIRMED'};}return path.endsWith('awaiting-review')?[tender]:tender;});render(<TerminalTenderReview onResolved={vi.fn()}/>);await select();evidence();fireEvent.click(screen.getByText('Submit independent verification'));await screen.findByText('Retry same terminal verification');expect(sessionStorage.getItem('pos-terminal-review-v1')).toBeTruthy();fireEvent.click(screen.getByText('Retry same terminal verification'));await screen.findByText(/CONFIRMED · Order/);const calls=vi.mocked(api).mock.calls.filter(call=>call[1]);expect(calls[0]).toEqual(calls[1]);});
it('does not acknowledge a mismatched verification response',async()=>{vi.mocked(api).mockImplementation(async(path,body)=>body?{...tender,orderId:'other-order',state:'CONFIRMED'}:path.endsWith('awaiting-review')?[tender]:tender);const resolved=vi.fn();render(<TerminalTenderReview onResolved={resolved}/>);await select();evidence();fireEvent.click(screen.getByText('Submit independent verification'));await waitFor(()=>expect(screen.getByRole('alert').textContent).toContain('uncertain'));expect(resolved).not.toHaveBeenCalled();expect(screen.queryByText(/CONFIRMED · Order/)).toBeNull();});

it('renders saved historical evidence for the selected terminal attempt',async()=>{
 vi.mocked(api).mockResolvedValue({...tender,state:'FAILED',currency:'INR',reviewedBy:'supervisor',
  reviewedAt:'2026-12-12T09:00:00Z',evidenceReference:'proof-123',reference:'terminal-123',reviewReason:'Terminal declined'});
 render(<TerminalTenderReview onResolved={vi.fn()}/>);
 fireEvent.change(screen.getByLabelText('Terminal order reference'),{target:{value:'order-1'}});
 fireEvent.change(screen.getByLabelText('Terminal attempt reference (optional)'),{target:{value:'attempt-1'}});
 fireEvent.click(screen.getByText('Find terminal tender'));
 await screen.findByText(/Verified by supervisor.*2026-12-12T09:00:00Z.*proof-123.*terminal-123.*Terminal declined/);
 expect(screen.getByText(/FAILED.*110.00 INR/)).toBeTruthy();
 expect(screen.getByLabelText('Verified outcome').matches(':disabled')).toBe(true);
 expect(api).toHaveBeenCalledWith('/payments/review/order-1?attemptId=attempt-1');
});
