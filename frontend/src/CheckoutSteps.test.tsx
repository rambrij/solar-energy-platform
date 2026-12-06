import { cleanup,render,screen,within } from '@testing-library/react';
import { afterEach,expect,it } from 'vitest';
import CheckoutSteps from './CheckoutSteps';
import {checkoutSteps} from './checkoutProgress';

afterEach(cleanup);
it.each(checkoutSteps)('announces %s as the only current step',stage=>{
 render(<CheckoutSteps stage={stage}/>);
 const steps=within(screen.getByRole('list',{name:'Shopping steps'})).getAllByRole('listitem');
 expect(steps.filter(step=>step.getAttribute('aria-current')==='step').map(step=>step.textContent)).toEqual([
  (checkoutSteps.indexOf(stage)+1)+' '+stage,
 ]);
});
