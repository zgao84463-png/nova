import test from 'node:test'
import assert from 'node:assert/strict'
import { createEpisodeUnlocker } from '../src/episode-unlock.js'

const deferred = () => { let resolve, reject; const promise = new Promise((a,b) => { resolve=a; reject=b }); return {promise,resolve,reject} }
function fixture() {
  const f={user:{email:'reader@example.com'},active:4,calls:[],accounts:[],busy:[],balance:900}
  f.unlock=createEpisodeUnlocker({currentUser:()=>f.user,isActive:(_,n)=>f.active===n,
    request:async(_,n)=>{f.calls.push(n);return f.request ? f.request(n) : {coins:f.balance-=300}},
    refreshAccount:async()=>({coins:f.balance}),applyAccount:a=>f.accounts.push(a),onBusy:b=>f.busy.push(b)})
  return f
}
test('duplicate in-flight attempts share one debit and one wallet response',async()=>{
  const f=fixture(),wait=deferred();f.request=()=>wait.promise
  const a=f.unlock(f.user,25,4),b=f.unlock(f.user,25,4)
  assert.equal(a,b);await Promise.resolve();await Promise.resolve()
  wait.resolve({coins:600});assert.equal(await a,true)
  assert.deepEqual(f.calls,[4]);assert.deepEqual(f.accounts,[{coins:600}]);assert.equal(f.busy.at(-1),false)
})
test('wallet updates are serialized and queued skipped episodes never debit',async()=>{
  const f=fixture(),wait=deferred();f.request=n=>n===4?wait.promise:{coins:300}
  const a=f.unlock(f.user,25,4);await Promise.resolve();await Promise.resolve()
  f.active=5;const skipped=f.unlock(f.user,25,5)
  f.active=6;const last=f.unlock(f.user,25,6)
  wait.resolve({coins:600});await a
  assert.equal(await skipped,false);assert.equal(await last,true)
  assert.deepEqual(f.calls,[4,6]);assert.deepEqual(f.accounts,[{coins:600},{coins:300}])
})
test('responses from a prior login cannot overwrite another account',async()=>{
  const f=fixture(),wait=deferred();f.request=()=>wait.promise
  const a=f.unlock(f.user,25,4);await Promise.resolve();await Promise.resolve()
  f.user={email:'other@example.com'};wait.resolve({coins:600});await a
  assert.deepEqual(f.accounts,[])
})
test('insufficient balance refreshes once without debiting and does not poison retries',async()=>{
  const f=fixture();f.balance=0;f.request=()=>{throw Object.assign(new Error('Insufficient coins'),{status:402})}
  await assert.rejects(f.unlock(f.user,25,4),{status:402})
  assert.deepEqual(f.accounts,[{coins:0}]);assert.equal(f.busy.at(-1),false)
  f.request=()=>({coins:600});assert.equal(await f.unlock(f.user,25,4),true)
})
test('failed network request is not silently retried or treated as insufficient balance',async()=>{
  const f=fixture();f.request=()=>{throw new Error('network failure')}
  await assert.rejects(f.unlock(f.user,25,4),/network failure/)
  assert.deepEqual(f.calls,[4]);assert.deepEqual(f.accounts,[])
})
test('an inactive episode or logged-out user cannot start spending',async()=>{
  const f=fixture();f.active=1
  assert.equal(await f.unlock(f.user,25,4),false)
  f.user=null;assert.equal(await f.unlock(null,25,1),false)
  assert.deepEqual(f.calls,[])
})
