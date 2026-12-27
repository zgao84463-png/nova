import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { ref } from 'vue'
import { assignmentMessage } from '../src/operator-assignment.js'
import { changePermission, dailyPermissions, permissionSummary, readOnlyPermissions } from '../src/operator-permissions.js'

const menus = [
  { id:'my-traffic', name:'我的投流数据', functions:[{key:'my-traffic.view',name:'本人概览'}] },
  { id:'marketing', name:'消耗与 ROI', functions:[{key:'marketing.view',name:'ROI 概览'},{key:'marketing.entry',name:'录入消耗'}] },
  { id:'watch', name:'观看数据', functions:[{key:'watch.view',name:'全站观看'},{key:'watch.export',name:'导出'}] }
]
const records = [
  {id:1, name:'第一组', username:'first', enabled:true},
  {id:2, name:'第二组', username:'second', enabled:false}
]
const link = {id:55,name:'推广 A',traffic_id:'traffic-a',operator_id:1}
const source = await readFile(new URL('../src/AdminOperators.vue', import.meta.url), 'utf8')
const setup = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')

function fixture() {
  const writes = [], prompts = []
  const state = { allow:false,failRead:false,failWrite:false,owner:1 }
  async function api(path, options) {
    if (options) {
      const body = JSON.parse(options.body)
      writes.push({path,method:options.method,body})
      if (state.failWrite) throw new Error('写入未成功')
      if (path.endsWith('/links/55')) state.owner = body.operatorId
      return
    }
    if (state.failRead) throw new Error('暂不可用')
    if (path.endsWith('/permission-options')) return menus
    if (path.endsWith('/permissions')) return {menus,granted:['watch.view']}
    if (path.endsWith('/traffic/options')) return {operators:records}
    const url = new URL(path,'https://example.invalid')
    let items
    if (url.pathname.endsWith('/links')) {
      const owner = url.searchParams.get('operatorId')
      items = !owner || Number(owner) === state.owner ? [{...link,operator_id:state.owner}] : []
    } else items = records.map(row=>({...row,linkCount:row.id===state.owner?1:0}))
    return {items,page:1,total:items.length,size:20}
  }
  const context = vm.createContext({
    defineProps:()=>({api,site:'GLOWS'}), ref, onMounted(){}, URLSearchParams,
    assignmentMessage, permissionSummary, readOnlyPermissions,
    useAdminConfirm:()=>async message=>{ prompts.push(message); return state.allow }
  })
  vm.runInContext(setup + '\nglobalThis.subject={edit,save,form,refresh,assign,viewLinks,links,rows,needsReload,toggle,error,message}', context)
  return {...context.subject,state,writes,prompts}
}

test('presets are limited to the named tasks and custom grants retain menu dependencies', () => {
  assert.deepEqual(readOnlyPermissions,['my-traffic.view','marketing.view'])
  assert.deepEqual(dailyPermissions,[...readOnlyPermissions,'library.view','library.preview','traffic.view','traffic.links.manage','marketing.entry'])
  const selected = changePermission(readOnlyPermissions,menus[2],'watch.export',true)
  assert.deepEqual(selected,[...readOnlyPermissions,'watch.view','watch.export'])
  assert.match(permissionSummary(menus,selected),/全部观众/)
  assert.deepEqual(changePermission(selected,menus[2],'watch.view',false),readOnlyPermissions)
})

test('creation starts disabled, cancellation retains the draft, confirmed grants use one POST', async () => {
  const s=fixture()
  await s.edit()
  assert.equal(s.form.value.enabled,false)
  assert.deepEqual([...s.form.value.permissions],readOnlyPermissions)
  Object.assign(s.form.value,{username:'test',name:'样本',password:'fixture-only',enabled:true,permissions:['watch.view']})
  await s.save()
  assert.equal(s.writes.length,0)
  assert.match(s.prompts[0],/全部观众/)
  assert.doesNotMatch(s.prompts[0],/fixture-only/)
  assert.equal(s.form.value.username,'test')
  s.state.allow=true
  await Promise.all([s.save(),s.save()])
  assert.equal(s.writes.length,1)
  assert.equal(s.writes[0].method,'POST')
  assert.deepEqual(s.writes[0].body.permissions,['watch.view'])
  assert.equal(s.form.value,null)
})

test('failed creation retains settings and the account is never enabled in a second request', async () => {
  const s=fixture()
  s.state.allow=true
  await s.edit()
  s.form.value.enabled=true
  s.state.failWrite=true
  await s.save()
  assert.equal(s.writes.length,1)
  assert.match(s.error.value,/未成功/)
  assert.deepEqual([...s.form.value.permissions],readOnlyPermissions)
})

test('disable warns about sessions and enabling reads actual grants before confirmation',async()=>{
  const s=fixture()
  await s.toggle(records[0])
  assert.match(s.prompts[0],/现有会话立即失效/)
  await s.toggle(records[1])
  assert.match(s.prompts[1],/全部观众/)
  assert.equal(s.writes.length,0)
  s.state.allow=true
  await s.toggle(records[1])
  assert.equal(s.writes[0].body.enabled,true)
  assert.ok(!Object.hasOwn(s.writes[0].body,'permissions'))
})

test('editing a stale profile cannot re-enable an account or overwrite permissions',async()=>{
  const s=fixture()
  await s.edit(records[0])
  s.form.value.name='新名称'
  await s.save()
  assert.deepEqual(s.writes[0].body,{id:1,name:'新名称',username:'first',password:''})
})

test('transfer cancellation restores the selection, confirmation refreshes counts and filtered dialog once',async()=>{
  const s=fixture()
  await s.refresh()
  await s.viewLinks(records[0])
  const target={value:'2'}
  await s.assign(link,{target})
  assert.equal(target.value,'1')
  assert.equal(s.writes.length,0)
  for(const text of ['GLOWS','traffic-a','第一组','第二组','已停用','当日充值','已录消耗','365 天回款','没有匹配记录'])assert.ok(s.prompts[0].includes(text))
  s.state.allow=true
  await Promise.all([s.assign(link,{target:{value:'2'}}),s.assign(link,{target:{value:'2'}})])
  assert.deepEqual(s.writes,[{path:'/api/admin/operators/links/55',method:'PUT',body:{operatorId:2,expectedOperatorId:1}}])
  assert.deepEqual(s.rows.value.items.map(row=>row.linkCount),[0,1])
  assert.equal(s.links.value.total,0)
})

test('a failed refresh clears stale ownership and retry is read-only',async()=>{
  const s=fixture()
  await s.refresh()
  s.state.allow=true
  s.state.failRead=true
  await s.assign(link,{target:{value:''}})
  assert.equal(s.writes[0].body.operatorId,null)
  assert.match(s.message.value,/已更新/)
  assert.equal(s.needsReload.value,true)
  assert.equal(s.links.value.items.length,0)
  assert.equal(s.rows.value.items.length,0)
  s.state.failRead=false
  await s.refresh()
  assert.equal(s.needsReload.value,false)
  assert.equal(s.links.value.items[0].operator_id,null)
  assert.equal(s.writes.length,1)
})
