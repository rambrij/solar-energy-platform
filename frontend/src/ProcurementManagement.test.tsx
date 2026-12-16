import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {fireEvent,render,screen,waitFor,cleanup} from '@testing-library/react';
import SupplierManagement from './SupplierManagement';
import PurchaseOrderManagement from './PurchaseOrderManagement';
import {vendorApi} from './api';
import {useSession} from './session';

vi.mock('./api',async original=>({...await original<typeof import('./api')>(),vendorApi:vi.fn()}));
vi.mock('./session',()=>({useSession:vi.fn()}));

const supplier={id:'supplier-1',name:'Solar Supply',contactName:'Ravi',email:'ravi@example.test',phone:'1234567890',
 addressLine1:'Market Road',addressLine2:null,city:'Pune',region:'Maharashtra',postalCode:'411001',countryCode:'IN',
 taxIdentifierType:'GSTIN',taxIdentifierValue:'TEST12345',paymentTerms:'30 days',internalNotes:'Internal only',
 status:'ACTIVE',version:0,createdAt:'2026-12-16T08:00:00Z',updatedAt:'2026-12-16T08:00:00Z'};
const po={id:'po-1',poNumber:'PO-000000000001',status:'SUBMITTED',supplierId:'supplier-1',supplierName:'Solar Supply',
 branchId:12,destinationType:'BRANCH',warehouseId:null,currency:'INR',expectedDeliveryDate:null,notes:null,
 createdBy:'maker',submittedBy:'maker',approvedBy:null,orderedBy:null,version:1,orderedQuantity:5,
 receivedQuantity:0,outstandingQuantity:5,createdAt:'2026-12-16T08:00:00Z',updatedAt:'2026-12-16T08:00:00Z',
 lines:[{id:1,productId:101,productSku:'SKU-101',productName:'Solar panel',supplierSku:'SUP-101',
  orderedQuantity:5,receivedQuantity:0,outstandingQuantity:5,unitPrice:10,notes:null}],auditHistory:[]};

function session(permissions:string[],username='maker'){
 vi.mocked(useSession).mockReturnValue({
  status:'authenticated',loading:false,refreshing:false,account:{
   username,tenantId:7,branchId:12,membershipId:'7:'+username,permissions,actorType:'VENDOR',
   availableActorTypes:['VENDOR']
  },error:null
 });
}
beforeEach(()=>{
 vi.mocked(vendorApi).mockImplementation(async(path:string)=>{
  if(path.startsWith('/suppliers?'))return {items:[],page:0,size:20,totalElements:0,totalPages:0};
  if(path.startsWith('/purchase-orders?'))return {items:[],page:0,size:20,totalElements:0,totalPages:0};
  if(path.startsWith('/suppliers?page='))return {items:[{id:'supplier-1',name:'Solar Supply',status:'ACTIVE'}],page:0,size:100,totalElements:1,totalPages:1};
  if(path==='/inventory/warehouses')return [];
  if(path==='/suppliers/supplier-1/products')return [];
  if(path==='/purchase-orders/po-1')return po;
  return {};
 });
});
afterEach(()=>{cleanup();vi.clearAllMocks();});

it('keeps the supplier create form hidden until an authorized user selects Add Supplier',async()=>{
 session(['SUPPLIER_VIEW','SUPPLIER_MANAGE']);
 render(<SupplierManagement/>);
 await screen.findByRole('table',{name:'Supplier directory'});
 expect(screen.queryByRole('form',{name:'Add supplier'})).toBeNull();
 fireEvent.click(screen.getByRole('button',{name:'Add Supplier'}));
 expect(screen.getByRole('form',{name:'Add supplier'})).toBeTruthy();
 expect(screen.getByLabelText('Supplier name')).toBeTruthy();
 expect(document.activeElement).toBe(screen.getByLabelText('Supplier name'));
});

it('does not expose supplier mutation controls to a read-only supplier user',async()=>{
 session(['SUPPLIER_VIEW']);
 render(<SupplierManagement/>);
 await screen.findByRole('table',{name:'Supplier directory'});
 expect(screen.queryByRole('button',{name:'Add Supplier'})).toBeNull();
 expect(screen.queryByRole('button',{name:'Edit'})).toBeNull();
 expect(screen.queryByRole('button',{name:'Deactivate'})).toBeNull();
});

it('keeps the purchase-order form hidden until Create Purchase Order is selected',async()=>{
 session(['PURCHASE_ORDER_VIEW','PURCHASE_ORDER_CREATE','SUPPLIER_VIEW','PRODUCT_VIEW']);
 render(<PurchaseOrderManagement/>);
 await screen.findByRole('table',{name:'Purchase order register'});
 expect(screen.queryByRole('form',{name:'Create purchase order'})).toBeNull();
 fireEvent.click(screen.getByRole('button',{name:'Create Purchase Order'}));
 expect(screen.getByRole('form',{name:'Create purchase order'})).toBeTruthy();
 expect(screen.getByLabelText('Supplier')).toBeTruthy();
 expect(document.activeElement).toBe(screen.getByLabelText('Supplier'));
 expect(screen.getByText('Create Draft')).toBeTruthy();
});

it('hides the approval action from the purchase-order maker even when the approver permission is present',async()=>{
 session(['PURCHASE_ORDER_VIEW','PURCHASE_ORDER_APPROVE']);
 vi.mocked(vendorApi).mockImplementation(async(path:string)=>{
  if(path.startsWith('/purchase-orders?'))return {items:[po],page:0,size:20,totalElements:1,totalPages:1};
  if(path==='/purchase-orders/po-1')return po;
  return [];
 });
 render(<PurchaseOrderManagement/>);
 await screen.findByRole('button',{name:'View details'});
 fireEvent.click(screen.getByRole('button',{name:'View details'}));
 await screen.findByRole('heading',{name:/PO-000000000001/});
 expect(screen.queryByRole('button',{name:'Approve'})).toBeNull();
});


it('shows receipt controls only with both persisted permissions and focuses the receipt form',async()=>{
 const ordered={...po,status:'ORDERED',version:3};
 vi.mocked(vendorApi).mockImplementation(async(path:string)=>{
  if(path.startsWith('/purchase-orders?'))return {items:[ordered],page:0,size:20,totalElements:1,totalPages:1};
  if(path==='/purchase-orders/po-1')return ordered;
  return [];
 });
 session(['PURCHASE_ORDER_VIEW','PURCHASE_ORDER_RECEIVE']);
 const first=render(<PurchaseOrderManagement/>);
 await screen.findByRole('button',{name:'View details'});
 fireEvent.click(screen.getByRole('button',{name:'View details'}));
 await screen.findByRole('heading',{name:/PO-000000000001/});
 expect(screen.getByRole('table',{name:'Purchase order line items'}).parentElement?.classList.contains('table-scroll')).toBe(true);
 expect(screen.queryByRole('button',{name:'Receive Items'})).toBeNull();
 first.unmount();

 session(['PURCHASE_ORDER_VIEW','PURCHASE_ORDER_RECEIVE','INVENTORY_RECEIVE']);
 render(<PurchaseOrderManagement/>);
 await screen.findByRole('button',{name:'View details'});
 fireEvent.click(screen.getByRole('button',{name:'View details'}));
 await screen.findByRole('heading',{name:/PO-000000000001/});
 fireEvent.click(screen.getByRole('button',{name:'Receive Items'}));
 expect(screen.getByRole('region',{name:'Receive purchase order items'})).toBeTruthy();
 expect(document.activeElement).toBe(screen.getByLabelText('Purchase-order line'));
});
