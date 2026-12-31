import test from 'node:test'
import assert from 'node:assert/strict'
import { restoreColumns, reportColumns, sortReportRows } from '../src/admin-report-table.js'

const columns=[
  {key:'link',pinned:true}, {key:'day',pinned:true}, {key:'spend',numeric:true},
  {key:'revenue',numeric:true}, {key:'action',default:false,sortable:false}
]

test('studio table restores known columns once and ignores damaged preferences',()=>{
  const prefs=restoreColumns(columns,[null,{key:'gone'},{key:'revenue',pinned:true},{key:'revenue'},{key:'day',visible:false}])
  assert.deepEqual(prefs.map(p=>p.key),['revenue','day','link','spend','action'])
  assert.deepEqual(reportColumns(columns,prefs,960).map(c=>c.key),['revenue','link','spend'])
  assert.ok(restoreColumns(columns,columns.map(c=>({key:c.key,visible:false})))[0].visible)
  assert.deepEqual(restoreColumns([],[]),[])
})

test('narrow viewport temporarily drops fixed columns without losing their saved order',()=>{
  const prefs=restoreColumns(columns,[])
  const check=width=>reportColumns(columns,prefs,width)
  assert.equal(check(300).filter(c=>c.fixed).length,0)
  assert.equal(check(550).filter(c=>c.fixed).length,1)
  assert.equal(check(1024).filter(c=>c.fixed).length,2)
  assert.equal(check(1024)[1].style.left,'180px')
  assert.deepEqual(check(300).map(c=>c.key),check(1024).map(c=>c.key))
  assert.equal(prefs.filter(p=>p.pinned).length,2)
})

test('report sorting computes derived values once per row and leaves missing values last',()=>{
  const rows=[{name:'A10',n:1},{name:'A2',n:null},{name:'A3',n:8}]
  let calls=0
  const byN={value:row=>{calls++;return row.n}}
  assert.deepEqual(sortReportRows(rows,byN,true).map(i=>i.n),[8,1,null])
  assert.equal(calls,rows.length)
  assert.deepEqual(sortReportRows(rows,byN,false).map(i=>i.n),[1,8,null])
  assert.deepEqual(sortReportRows(rows,{key:'name'},false).map(i=>i.name),['A2','A3','A10'])
  assert.equal(sortReportRows(rows,{sortable:false},true),rows)
  assert.equal(rows[0].name,'A10')
})

test('new drama ROI sits next to the saved label and keeps later choices',()=>{
  const fields=[{key:'label'},{key:'dramaRoi',after:'label'},{key:'visits'}]
  const old=[{key:'label',pinned:true},{key:'visits',visible:false}]
  const prefs=restoreColumns(fields,old)
  assert.deepEqual(prefs.map(p=>p.key),['label','dramaRoi','visits'])
  assert.ok(prefs[0].pinned && prefs[1].visible && !prefs[2].visible)
  const custom=[...old,{key:'dramaRoi',visible:false}]
  assert.deepEqual(restoreColumns(fields,custom).map(p=>p.key),['label','visits','dramaRoi'])
  assert.equal(restoreColumns(fields,custom)[2].visible,false)
})
