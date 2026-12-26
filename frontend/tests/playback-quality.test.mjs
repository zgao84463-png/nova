import test from 'node:test'
import assert from 'node:assert/strict'
import {qualityWindow} from '../src/playback-quality.js'
function fixture(){
  let now=0
  const tasks=new Map(),events=[]
  const timers={setTimeout(fn,ms){tasks.set(fn,now+ms);return fn},clearTimeout(fn){tasks.delete(fn)}}
  const q=qualityWindow(k=>events.push(k),()=>events.push('send'),()=>now,timers)
  return {q,events,tick(t){now=t;for(const [fn,due] of [...tasks])if(tasks.has(fn)&&due<=now){tasks.delete(fn);fn()}}}
}
test('only foreground stalls of at least 400ms within the initial 10s count',()=>{
  const {q,tick,events}=fixture()
  q.waiting();tick(2000);q.playing()
  q.waiting();tick(2399);q.playing()
  tick(3200);q.waiting();tick(3300);q.waiting();tick(3600);q.playing()
  tick(11700);q.waiting();tick(12200);q.finish()
  assert.deepEqual(events,['STALL','OBSERVED','send'])
})
test('pause, seek or exit ends the sample once without claiming a smooth ten seconds',()=>{
  const {q,tick,events}=fixture()
  q.finish();q.playing();q.waiting();tick(200);q.finish();q.playing();tick(20000)
  assert.deepEqual(events,['send'])
})
test('a confirmed stall survives early departure',()=>{
  const {q,tick,events}=fixture()
  q.playing();q.waiting();tick(900);q.finish();tick(11000)
  assert.deepEqual(events,['STALL','send'])
})
test('repeated playing does not reset the observation window',()=>{
  const {q,tick,events}=fixture()
  q.playing();tick(9999);q.playing();tick(10000)
  assert.deepEqual(events,['OBSERVED','send'])
})
