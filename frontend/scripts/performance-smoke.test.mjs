import test from 'node:test';
import assert from 'node:assert/strict';
import { assessResults, parseArgs, percentile, runLoad, validateActors } from './performance-smoke.mjs';

test('percentile uses nearest-rank values and handles empty samples', () => {
  assert.equal(percentile([],0.95),null);
  assert.equal(percentile([5,1,3,2,4],0.50),3);
  assert.equal(percentile([5,1,3,2,4],0.95),5);
});
test('argument parser keeps the documented NFR thresholds', () => {
  const options=parseArgs(['--base-url','https://staging.example/','--actors-file','./actors.json',
    '--duration-seconds','30','--rps','10','--max-concurrency','50','--min-actors','10']);
  assert.equal(options.baseUrl,'https://staging.example');
  assert.equal(options.maxReadP95Ms,500);
  assert.equal(options.maxWriteP95Ms,1000);
  assert.throws(()=>parseArgs(['--base-url','https://staging.example','--actors-file','./actors.json','--max-error-rate','1.5']),/between 0 and 1/);
});
test('actor validation restricts paths and prevents authorization substitution', () => {
  assert.throws(()=>validateActors([{token:'opaque-token',path:'https://evil.invalid/api/v1/data'}]),/relative \/api\/v1/);
  assert.throws(()=>validateActors([{token:'opaque-token',path:'/api/v1/data',headers:{Authorization:'forged'}}]),/cannot be overridden/);
});
test('mutations require explicit opt-in and an idempotency header', () => {
  assert.throws(()=>validateActors([{token:'opaque-token',path:'/api/v1/vendor/products',method:'POST'}]),/explicit --allow-mutations/);
  assert.throws(()=>validateActors([{token:'opaque-token',path:'/api/v1/vendor/products',method:'POST',idempotencyKeyHeader:'Idempotency-Key'}],true),/requires idempotencyKeyHeader/);
  const accepted=validateActors([{token:'opaque-token',requests:[{method:'POST',path:'/api/v1/vendor/roles',idempotencyKeyHeader:'Idempotency-Key',body:{}}]}],true);
  assert.equal(accepted[0].requests[0].method,'POST');
});
test('load runner enforces minimum actors and reports p95 thresholds', async () => {
  const actors=validateActors([{token:'token-one',path:'/api/v1/vendor/products'},{token:'token-two',path:'/api/v1/vendor/products'}]);
  const options={baseUrl:'https://staging.example',durationSeconds:0.06,requestsPerSecond:50,
    maxConcurrency:1,minActors:2,timeoutMs:100,maxReadP95Ms:500,maxWriteP95Ms:1000,maxErrorRate:0};
  const fake=async()=>({type:'read',durationMs:1,status:200,ok:true});
  const result=await runLoad(options,actors,fake);
  assert.ok(result.report.attemptedRequests>=2);
  assert.equal(result.report.failedRequests,0);
  assert.equal(result.report.maxInFlight,1);
  assert.deepEqual(result.thresholdFailures,[]);
  assert.deepEqual(assessResults(result.report,{...options,maxReadP95Ms:0.5}),['read p95 exceeds configured threshold']);
  await assert.rejects(runLoad({...options,minActors:3},actors,fake),/below --min-actors/);
});
