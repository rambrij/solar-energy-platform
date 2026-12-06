import {checkoutSteps,type CheckoutStage} from './checkoutProgress';
export default function CheckoutSteps({stage}:{stage:CheckoutStage}){
 const current=checkoutSteps.indexOf(stage);
 return <ol className="shopping-steps" aria-label="Shopping steps">{checkoutSteps.map((label,index)=>{
  const done=index<current,active=index===current;
  return <li key={label} className={done?'step-done':active?'step-current':undefined} aria-current={active?'step':undefined}><strong aria-hidden="true">{done?'✓':index+1}</strong> {label}{done&&<span className="visually-hidden"> (done)</span>}</li>;
 })}</ol>;
}
