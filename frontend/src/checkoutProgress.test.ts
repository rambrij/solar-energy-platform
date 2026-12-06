import {expect,it} from 'vitest';
import {checkoutSteps} from './checkoutProgress';
it('lists the four customer checkout steps in order',()=>{
 expect(checkoutSteps).toEqual(['Cart','Address','Payment','Order Confirmation']);
});
