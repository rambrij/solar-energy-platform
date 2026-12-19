export type Receipt = {customer_id?:number|null;exchange_return_id?:string;exchange_credit?:number;exchange_difference?:number;payment_mode?:string;buyer?:import("./BuyerDetailsForm").BuyerDetails|null;tenders?:{method:string;appliedAmount:number;orderTotal:number;cashReceived:number;changeGiven:number;reference?:string;paymentMode?:string;collectedBy?:string;collectedAt?:string}[];id:string;payment_method?:string;payment_reference?:string;receipt_number:number;branch_id:number;total:number;cash_received:number;change_given:number;tax_invoice:boolean;copy?:boolean;receipt_seller_name?:string|null;receipt_outlet_name?:string|null;issued_at?:string|number|null;invoices:{invoice_number:string;seller_name:string;outlet_name:string;issued_at?:string|number|null}[];items:{name:string;description?:string|null;quantity:number;price:number;list_price?:number;discount?:number;discount_percent?:number;tax:number;tax_rate:number;total:number}[]};

export function hasIssuedPosReceipt(receipt: Receipt | null | undefined): receipt is Receipt {
  return !!receipt &&
    typeof receipt.id === 'string' && receipt.id.length > 0 &&
    Number.isSafeInteger(receipt.branch_id) && receipt.branch_id > 0 &&
    Number.isSafeInteger(receipt.receipt_number) && receipt.receipt_number > 0 &&
    Array.isArray(receipt.items) && Array.isArray(receipt.invoices);
}
