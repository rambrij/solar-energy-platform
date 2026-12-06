import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import CustomerRequests from './CustomerRequests';
import {marketplaceApi} from './marketplaceApi';

vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));
afterEach(()=>{cleanup();vi.resetAllMocks();});

it('shows linked requests and vendor-scheduled surveys and refreshes their status',async()=>{
 const request={id:44,vendorName:'Saumya Solar Rooftops',productName:'Solar panel',message:'Please survey my roof',
  status:'NEW',createdAt:'2026-12-05T09:00:00Z',surveys:[{id:7,status:'SCHEDULED',scheduledAt:'2026-12-06T09:00:00Z'}]};
 vi.mocked(marketplaceApi).mockResolvedValueOnce([request])
  .mockResolvedValueOnce([{...request,status:'CONTACTED',surveys:[{...request.surveys[0],status:'COMPLETED'}]}]);
 render(<CustomerRequests/>);
 fireEvent.click(screen.getByRole('button',{name:'Load your requests'}));
 expect(await screen.findByText('Request #44 · Saumya Solar Rooftops')).toBeTruthy();
 expect(screen.getByText(/Site survey · SCHEDULED/)).toBeTruthy();
 fireEvent.click(screen.getByRole('button',{name:'Refresh requests'}));
 expect(await screen.findByText(/Site survey · COMPLETED/)).toBeTruthy();
 expect(screen.getByText(/Solar panel · CONTACTED/)).toBeTruthy();
 expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/requests');
});

it('confirms the displayed appointment version and reloads the confirmation',async()=>{
 const survey={id:7,status:'SCHEDULED',scheduledAt:'2099-01-01T10:00:00Z',version:3};
 const request={id:44,vendorName:'Saumya Solar Rooftops',productName:null,message:'Survey request',
  status:'CONTACTED',createdAt:'2026-12-05T09:00:00Z',surveys:[survey]};
 vi.mocked(marketplaceApi).mockResolvedValueOnce([request]).mockResolvedValueOnce({confirmed:true})
  .mockResolvedValueOnce([{...request,surveys:[{...survey,confirmedAt:'2026-12-05T10:00:00Z',version:4}]}]);
 render(<CustomerRequests/>);
 fireEvent.click(screen.getByRole('button',{name:'Load your requests'}));
 fireEvent.click(await screen.findByRole('button',{name:'Confirm appointment'}));
 expect(await screen.findByText('Appointment confirmed')).toBeTruthy();
 expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/site-surveys/7/confirmation','POST',{expectedVersion:3});
 expect(screen.queryByRole('button',{name:'Confirm appointment'})).toBeNull();
});
