#!/usr/bin/env node
import { readFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import { performance } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';

const defaults = {
  baseUrl: process.env.PERF_BASE_URL || '',
  actorsFile: process.env.PERF_ACTORS_FILE || '',
  durationSeconds: 60, requestsPerSecond: 100, maxConcurrency: 1000,
  minActors: 1, maxReadP95Ms: 500, maxWriteP95Ms: 1000,
  maxErrorRate: 0.01, timeoutMs: 10000, allowMutations: false,
};
function numberOption(name, value, integer) {
  const number = Number(value);
  if (!Number.isFinite(number) || number <= 0 || (integer && !Number.isInteger(number))) {
    throw new Error('--' + name + ' must be a positive ' + (integer ? 'integer' : 'number'));
  }
  return number;
}
export function parseArgs(args) {
  const options = { ...defaults, showHelp: false };
  const names = new Map([
    ['--base-url','baseUrl'],['--actors-file','actorsFile'],
    ['--duration-seconds','durationSeconds'],['--rps','requestsPerSecond'],
    ['--max-concurrency','maxConcurrency'],['--min-actors','minActors'],
    ['--max-read-p95-ms','maxReadP95Ms'],['--max-write-p95-ms','maxWriteP95Ms'],
    ['--max-error-rate','maxErrorRate'],['--timeout-ms','timeoutMs'],
  ]);
  for (let i=0;i<args.length;i+=1) {
    const arg=args[i];
    if(arg==='--help'||arg==='-h'){options.showHelp=true;continue;}
    if(arg==='--allow-mutations'){options.allowMutations=true;continue;}
    const equals=arg.indexOf('=');
    const name=equals<0?arg:arg.slice(0,equals);
    const key=names.get(name);
    if(!key)throw new Error('Unknown option: '+name);
    const value=equals<0?args[++i]:arg.slice(equals+1);
    if(value===undefined||value==='')throw new Error('Missing value for '+name);
    options[key]=value;
  }
  if(options.showHelp)return options;
  options.durationSeconds=numberOption('duration-seconds',options.durationSeconds,false);
  options.requestsPerSecond=numberOption('rps',options.requestsPerSecond,false);
  options.maxConcurrency=numberOption('max-concurrency',options.maxConcurrency,true);
  options.minActors=numberOption('min-actors',options.minActors,true);
  options.maxReadP95Ms=numberOption('max-read-p95-ms',options.maxReadP95Ms,false);
  options.maxWriteP95Ms=numberOption('max-write-p95-ms',options.maxWriteP95Ms,false);
  options.timeoutMs=numberOption('timeout-ms',options.timeoutMs,true);
  options.maxErrorRate=Number(options.maxErrorRate);
  if(!Number.isFinite(options.maxErrorRate)||options.maxErrorRate<0||options.maxErrorRate>1)
    throw new Error('--max-error-rate must be between 0 and 1');
  if(!options.baseUrl||!options.actorsFile)throw new Error('Set --base-url and --actors-file');
  const base=new URL(options.baseUrl);
  if(base.protocol!=='https:'&&base.protocol!=='http:')throw new Error('--base-url must use HTTP or HTTPS');
  options.baseUrl=base.toString().replace(/\/+$/,'');
  return options;
}
export function percentile(values,fraction) {
  if(!Array.isArray(values)||values.length===0)return null;
  if(!Number.isFinite(fraction)||fraction<=0||fraction>1)throw new Error('fraction must be in (0, 1]');
  const sorted=[...values].sort((a,b)=>a-b);
  return sorted[Math.max(0,Math.ceil(fraction*sorted.length)-1)];
}
export function validateActors(document,allowMutations=false) {
  if(!Array.isArray(document)||document.length===0)throw new Error('Actor file must be a non-empty JSON array');
  return document.map((actor,actorIndex)=>{
    if(!actor||typeof actor.token!=='string'||!actor.token.trim())
      throw new Error('Actor '+actorIndex+' must contain a non-empty token');
    const source=Array.isArray(actor.requests)?actor.requests:(actor.path?[actor]:[]);
    if(source.length===0)throw new Error('Actor '+actorIndex+' must contain requests');
    const requests=source.map((request,requestIndex)=>{
      const method=String(request.method||'GET').toUpperCase();
      if(!['GET','HEAD','POST','PUT','PATCH','DELETE'].includes(method))throw new Error('Unsupported HTTP method: '+method);
      if(typeof request.path!=='string'||!request.path.startsWith('/api/v1/')||request.path.startsWith('//'))
        throw new Error('Request path must be a relative /api/v1/... application route');
      const target=new URL(request.path,'https://performance.invalid');
      if(target.origin!=='https://performance.invalid')throw new Error('Cross-origin paths are not allowed');
      const readOnly=method==='GET'||method==='HEAD';
      if(!readOnly&&!allowMutations)throw new Error('Mutations require explicit --allow-mutations');
      if(!readOnly&&(typeof request.idempotencyKeyHeader!=='string'||!request.idempotencyKeyHeader.trim()))
        throw new Error('Mutation '+actorIndex+':'+requestIndex+' requires idempotencyKeyHeader');
      if(request.headers!==undefined&&(!request.headers||typeof request.headers!=='object'||Array.isArray(request.headers)))
        throw new Error('Request headers must be a JSON object');
      if(request.headers&&Object.keys(request.headers).some(key=>key.toLowerCase()==='authorization'))
        throw new Error('Authorization cannot be overridden by an actor request');
      return {method,path:request.path,headers:request.headers||{},body:request.body,idempotencyKeyHeader:request.idempotencyKeyHeader||''};
    });
    return {name:actor.name||'actor-'+actorIndex,token:actor.token,requests};
  });
}
export function assessResults(report,options) {
  const failures=[];
  if(report.read.requests>0&&report.read.p95Ms>options.maxReadP95Ms)failures.push('read p95 exceeds configured threshold');
  if(report.write.requests>0&&report.write.p95Ms>options.maxWriteP95Ms)failures.push('write p95 exceeds configured threshold');
  if(report.errorRate>options.maxErrorRate)failures.push('error rate exceeds configured threshold');
  if(report.droppedForConcurrency>0)failures.push('scheduled requests were dropped at the concurrency ceiling');
  return failures;
}
function summarize(samples) {
  const values=samples.map(item=>item.durationMs);
  return {
    requests:samples.length,p50Ms:percentile(values,0.50),p95Ms:percentile(values,0.95),
    p99Ms:percentile(values,0.99),
    meanMs:values.length?Number((values.reduce((sum,value)=>sum+value,0)/values.length).toFixed(2)):null,
  };
}
async function issueRequest(baseUrl,actor,request,timeoutMs) {
  const headers=new Headers(request.headers);
  headers.set('Authorization','Bearer '+actor.token);
  if(request.body!==undefined)headers.set('Content-Type','application/json');
  if(request.idempotencyKeyHeader)headers.set(request.idempotencyKeyHeader,randomUUID());
  const controller=new AbortController();
  const timeout=setTimeout(()=>controller.abort(),timeoutMs);
  const started=performance.now();
  try {
    const response=await fetch(new URL(request.path,baseUrl),{
      method:request.method,headers,signal:controller.signal,
      ...(request.body===undefined?{}:{body:JSON.stringify(request.body)}),
    });
    return {type:request.method==='GET'||request.method==='HEAD'?'read':'write',
      durationMs:performance.now()-started,status:response.status,ok:response.ok};
  } catch(error) {
    return {type:request.method==='GET'||request.method==='HEAD'?'read':'write',
      durationMs:performance.now()-started,status:0,ok:false,
      error:error instanceof Error?error.name+': '+error.message:'request failed'};
  } finally {clearTimeout(timeout);}
}
export async function runLoad(options,actors,fetchRequest=issueRequest) {
  if(actors.length<options.minActors)
    throw new Error('Actor entries ('+actors.length+') are below --min-actors ('+options.minActors+')');
  const startedAt=performance.now();
  const durationMs=options.durationSeconds*1000;
  const scheduled=Math.floor(options.requestsPerSecond*options.durationSeconds);
  const results=[];
  const active=new Set();
  let droppedForConcurrency=0,maxInFlight=0,requestCursor=0;
  for(let index=0;index<scheduled;index+=1){
    const target=startedAt+index*(1000/options.requestsPerSecond);
    const delay=target-performance.now();
    if(delay>0)await sleep(delay);
    if(performance.now()-startedAt>durationMs)break;
    if(active.size>=options.maxConcurrency){droppedForConcurrency+=1;continue;}
    const actor=actors[index%actors.length];
    const request=actor.requests[requestCursor%actor.requests.length];
    requestCursor+=1;
    let promise;
    promise=fetchRequest(options.baseUrl,actor,request,options.timeoutMs)
      .then(result=>results.push(result))
      .finally(()=>active.delete(promise));
    active.add(promise);
    maxInFlight=Math.max(maxInFlight,active.size);
  }
  await Promise.all(active);
  const elapsedSeconds=Math.max((performance.now()-startedAt)/1000,0.001);
  const reads=results.filter(item=>item.type==='read');
  const writes=results.filter(item=>item.type==='write');
  const failures=results.filter(item=>!item.ok);
  const denominator=results.length+droppedForConcurrency;
  const report={
    scheduledRequests:scheduled,attemptedRequests:results.length,
    completedRequests:results.length-failures.length,failedRequests:failures.length,
    droppedForConcurrency,maxInFlight,elapsedSeconds:Number(elapsedSeconds.toFixed(2)),
    achievedRequestsPerSecond:Number((results.length/elapsedSeconds).toFixed(2)),
    errorRate:denominator?Number((failures.length/denominator).toFixed(4)):0,
    read:summarize(reads),write:summarize(writes),
    statusCounts:failures.reduce((counts,item)=>{const key=String(item.status);counts[key]=(counts[key]||0)+1;return counts;},{}),
    sampleErrors:failures.filter(item=>item.error).slice(0,10).map(item=>item.error),
  };
  return {report,thresholdFailures:assessResults(report,options)};
}
export function usage() {
  return [
    'Token-based API performance smoke harness; bearer tokens are never printed.',
    'npm run perf:api -- --base-url https://staging.example --actors-file ./perf-actors.json',
    '--duration-seconds 60 --rps 100 --max-concurrency 1000 --min-actors 1000',
    '--max-read-p95-ms 500 --max-write-p95-ms 1000 --max-error-rate 0.01',
    'Actor JSON: [{ "token": "<short-lived staging JWT>", "requests": [{ "method": "GET", "path": "/api/v1/vendor/products?page=0&size=20" }] }]',
    'Writes require --allow-mutations and idempotencyKeyHeader. Use staging test identities only.',
  ].join('\n');
}
async function main() {
  const options=parseArgs(process.argv.slice(2));
  if(options.showHelp){process.stdout.write(usage()+'\n');return;}
  const document=JSON.parse(await readFile(options.actorsFile,'utf8'));
  const actors=validateActors(document,options.allowMutations);
  const result=await runLoad(options,actors);
  process.stdout.write(JSON.stringify({
    baseUrl:options.baseUrl,uniqueActorEntries:actors.length,
    thresholds:{maxReadP95Ms:options.maxReadP95Ms,maxWriteP95Ms:options.maxWriteP95Ms,maxErrorRate:options.maxErrorRate},
    ...result.report,thresholdFailures:result.thresholdFailures,
  },null,2)+'\n');
  if(result.thresholdFailures.length)process.exitCode=1;
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){
  main().catch(error=>{process.stderr.write((error instanceof Error?error.message:'Performance smoke failed')+'\n');process.exitCode=1;});
}
