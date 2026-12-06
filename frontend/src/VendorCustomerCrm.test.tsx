import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import VendorCustomerCrm from './VendorCustomerCrm';
const {apiMock,sessionMock}=vi.hoisted(()=>({apiMock:vi.fn(),sessionMock:vi.fn()}));
vi.mock('./api',()=>({vendorApi:apiMock}));vi.mock('./session',()=>({useSession:sessionMock}));
const customer={relationshipId:'rel-vendor-a-91',customerId:91,displayName:'Customer 91',consentAt:'2026-11-01T10:00:00Z',provenance:'CUSTOMER_AUTHENTICATED_POS_CONSENT'};
const note={id:12,relationshipId:'rel-vendor-a-91',note:'Asked for a rooftop survey',createdBy:'sales@vendor.test',updatedBy:'sales@vendor.test',createdAt:'2026-11-01T10:00:00Z',updatedAt:'2026-11-01T10:00:00Z',version:0};
beforeEach(()=>{sessionMock.mockReturnValue({account:{username:'sales@vendor.test',tenantId:7,permissions:['CUSTOMER_RELATION_VIEW','CRM_NOTE_VIEW','CRM_NOTE_CREATE','CRM_NOTE_UPDATE']}});
 apiMock.mockImplementation((path:string,method='GET')=>{if(path==='/customers')return Promise.resolve([customer]);if(path==='/customers/rel-vendor-a-91/crm-notes'&&method==='GET')return Promise.resolve([note]);if(path==='/customers/rel-vendor-a-91/crm-notes'&&method==='POST')return Promise.resolve(note);return Promise.resolve([]);});});
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('loads linked customer relationships and their private notes',async()=>{render(<VendorCustomerCrm/>);expect(await screen.findByText('Customer 91')).toBeTruthy();expect(await screen.findByText('Asked for a rooftop survey')).toBeTruthy();expect(apiMock).toHaveBeenCalledWith('/customers');expect(apiMock).toHaveBeenCalledWith('/customers/rel-vendor-a-91/crm-notes');});
it('creates a private note with a reason and reloads the note list',async()=>{render(<VendorCustomerCrm/>);await screen.findByText('Asked for a rooftop survey');fireEvent.click(screen.getByRole('button',{name:'Add private note'}));fireEvent.change(screen.getByLabelText('Note'),{target:{value:'Survey scheduled'}});fireEvent.change(screen.getByLabelText('Reason for change'),{target:{value:'Customer follow-up'}});fireEvent.click(screen.getByRole('button',{name:'Add private note'}));await waitFor(()=>expect(apiMock).toHaveBeenCalledWith('/customers/rel-vendor-a-91/crm-notes','POST',{note:'Survey scheduled',reason:'Customer follow-up'}));expect(await screen.findByText('Private note added.')).toBeTruthy();});

it('keeps the lead inbox out of CRM even when the vendor can view leads',async()=>{
 const {account}=sessionMock();
 sessionMock.mockReturnValue({account:{...account,permissions:[...account.permissions,'LEAD_VIEW']}});
 render(<VendorCustomerCrm/>);
 await screen.findByText('Customer 91');
 expect(screen.queryByRole('button',{name:'Enquiries'})).toBeNull();
 expect(apiMock).not.toHaveBeenCalledWith('/leads');
});
