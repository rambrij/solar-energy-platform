import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import VendorDirectory from './VendorDirectory';
import {marketplaceApi} from './marketplaceApi';
vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));
afterEach(()=>{cleanup();vi.resetAllMocks();sessionStorage.clear();});
const result={query:'',page:0,size:12,totalElements:25,totalPages:3,items:[{id:1,slug:'solar-shop',name:'Solar Shop'}]};
it('browses public cards with selected storefront and server paging',async()=>{vi.mocked(marketplaceApi).mockResolvedValueOnce(result).mockResolvedValueOnce({...result,page:1,items:[{id:13,slug:'solar-13',name:'Partner 13'}]});render(<VendorDirectory selectedSlug="solar-shop"/>);const link=await screen.findByRole('link',{name:'Solar Shop'});expect(link.getAttribute('aria-current')).toBe('page');expect(link.getAttribute('href')).toBe('/vendors/solar-shop');fireEvent.click(screen.getByText('Next vendors'));await screen.findByText('Partner 13');expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/marketplace/directory?q=&page=1&size=12');});
it('searches on submit, resets page and clears search without mutating a cart',async()=>{sessionStorage.setItem('saved-cart-attempt','keep');vi.mocked(marketplaceApi).mockResolvedValue(result);render(<VendorDirectory selectedSlug="other"/>);await screen.findByText('Solar Shop');fireEvent.change(screen.getByLabelText('Search solar vendors'),{target:{value:'  Panel Store  '}});expect(marketplaceApi).toHaveBeenCalledTimes(1);fireEvent.click(screen.getByText('Search vendors'));await waitFor(()=>expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/marketplace/directory?q=Panel+Store&page=0&size=12'));await screen.findByText('Solar Shop');fireEvent.click(screen.getByText('Clear vendor search'));await waitFor(()=>expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/marketplace/directory?q=&page=0&size=12'));expect(sessionStorage.getItem('saved-cart-attempt')).toBe('keep');expect(vi.mocked(marketplaceApi).mock.calls.every(call=>call.length===1)).toBe(true);});
it('clears stale rows on errors and retries the same directory page',async()=>{vi.mocked(marketplaceApi).mockResolvedValueOnce(result).mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({...result,page:1});render(<VendorDirectory selectedSlug=""/>);await screen.findByText('Solar Shop');fireEvent.click(screen.getByText('Next vendors'));await screen.findByRole('alert');expect(screen.queryByText('Solar Shop')).toBeNull();fireEvent.click(screen.getByText('Retry vendor directory'));await screen.findByText('Solar Shop');expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/marketplace/directory?q=&page=1&size=12');});
it('renders empty search and ignores an abandoned response after unmount',async()=>{vi.mocked(marketplaceApi).mockResolvedValueOnce({...result,items:[],totalElements:0,totalPages:0});const view=render(<VendorDirectory selectedSlug=""/>);await screen.findByText('No vendors found');expect((screen.getByText('Next vendors') as HTMLButtonElement).disabled).toBe(true);view.unmount();let resolve!:(v:typeof result)=>void;vi.mocked(marketplaceApi).mockImplementation(()=>new Promise(r=>{resolve=r;}));const other=render(<VendorDirectory selectedSlug=""/>);other.unmount();resolve(result);await Promise.resolve();expect(screen.queryByText('Solar Shop')).toBeNull();});


it('links the public solar hero directly to the vendor directory',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValue({query:'',page:0,size:12,totalElements:0,totalPages:0,items:[]});
 render(<VendorDirectory selectedSlug=""/>);
 expect(screen.getByRole('heading',{name:'Find the right solar setup.'})).toBeTruthy();
 expect(screen.getByRole('link',{name:'Browse solar vendors'}).getAttribute('href')).toBe('#vendor-directory');
 expect(screen.getByRole('region',{name:'Vendors'}).id).toBe('vendor-directory');
 await screen.findByText('No vendors found');
});
