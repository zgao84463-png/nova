import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createSSRApp } from 'vue'
import { renderToString } from '@vue/server-renderer'

const server = await createServer({ server: { middlewareMode: true, ws: false }, appType: 'custom' })
let Dialog
try {
  Dialog = (await server.ssrLoadModule('/src/AdminOrderDialog.vue')).default
} finally {
  await server.close()
}
async function render(items, props={}) {
  const context={}
  await renderToString(createSSRApp(Dialog,{details:{items,total:items.length,page:1,size:20},...props}),context)
  return context.teleports.body
}
test('order attempts share one row with distinct browser and expiration labels',async()=>{
  const html=await render([{id:'one',status:'PENDING',result:'FAILED',failure_records:6,
    failure_verified:'余额不足',failure_browser:'安全码错误',failure_expired:true,failure_reason_label:'余额不足'}])
  assert.equal(html.match(/class="od-row"/g).length,1)
  assert.equal(html.match(/余额不足/g).length,1)
  assert.match(html,/浏览器上报 · 未核验.*安全码错误.*支付会话已过期.*共 6 条记录/s)
  assert.doesNotMatch(html,/导出当前页/)
})
test('a recovered payment retains success and authorized export',async()=>{
  const html=await render([{id:'two',result:'SUCCESS',failure_records:1,failure_verified:'银行卡被拒'}],{allowExport:true})
  assert.match(html,/最终支付成功/)
  assert.match(html,/导出当前页/)
  assert.doesNotMatch(html,/未支付/)
})
test('query errors do not present as an empty result',async()=>{
  const html=await render([],{error:'查询失败'})
  assert.match(html,/查询失败/)
  assert.doesNotMatch(html,/没有匹配的订单/)
})

test('pending verification is separate from terminal, expired and paid outcomes',async()=>{
  const html=await render([{id:'pending',status:'PENDING',result:'REQUIRES_ACTION',failure_records:1,failure_verified:'需验证'}])
  assert.match(html,/待验证/)
  assert.match(html,/未计入最终失败/)
  assert.match(html,/value="EXPIRED"/)
  assert.doesNotMatch(html,/>失败<\/span>/)
})
