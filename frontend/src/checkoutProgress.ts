export const checkoutSteps=['Cart','Address','Payment','Order Confirmation'] as const;
export type CheckoutStage=typeof checkoutSteps[number];
