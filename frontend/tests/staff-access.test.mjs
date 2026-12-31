import test from 'node:test'
import assert from 'node:assert/strict'
import { allowedPanels, assignedRoles, previewAccess, roleTemplates, toggleFunction } from '../src/staff-access.js'

const directory = {
  sites: ['nova', 'glows'],
  shared: ['library.edit', 'comments.view', 'comments.review'],
  roles: [
    { id: 1, enabled: true, permissions: ['library.view', 'library.edit', 'library.publish'] },
    { id: 2, enabled: true, permissions: ['library.view', 'orders.view'] },
    { id: 3, enabled: false, permissions: ['users.view'] },
    { id: 4, enabled: true, permissions: ['library.view', 'library.edit'] },
  ]
}

test('employee preview merges active roles for each site and excludes unassigned shared actions', () => {
  const assignments = { nova:[1,2,3], glows:[2] }
  const { grants, blocked } = previewAccess(directory, assignments)
  assert.deepEqual([...grants.nova], ['library.view','library.publish','orders.view'])
  assert.deepEqual([...grants.glows], ['library.view','orders.view'])
  assert.deepEqual(blocked, ['library.edit'])
  assert.equal(assignedRoles(directory.roles, assignments, 'nova').length, 3)
  assignments.glows = [4]
  assert.ok(previewAccess(directory, assignments).grants.nova.has('library.edit'))
  assert.equal(previewAccess(directory, {}).grants.nova.size, 0)
})

test('employee menus follow explicit view grants without exposing root controls or changing admin labels', () => {
  const panels = ['access','users','operators','traffic','orders','billing'].map(id => ({id,name:id}))
  assert.deepEqual(allowedPanels(panels, ['traffic.view','orders.export','users.view']), [
    {id:'users',name:'users'}, {id:'traffic',name:'投流分析'}
  ])
  assert.equal(panels[3].name, 'traffic')
  assert.deepEqual(allowedPanels(panels, []), [])
})

test('view and export dependencies are added or withdrawn together', () => {
  for (const [id, required] of [['watch','details'],['traffic','groups']]) {
    const menu = { id, functions:['view',required,'export'].map(action=>({key:id+'.'+action})) }
    const next = toggleFunction(['orders.view'],menu,id+'.export',true)
    assert.ok(next.includes(id+'.'+required) && next.includes(id+'.view'))
    assert.deepEqual(toggleFunction(next,menu,id+'.view',false),['orders.view'])
    assert.deepEqual(toggleFunction(next,menu,id+'.'+required,false),['orders.view',id+'.view'])
  }
})

test('role templates contain only complete menu grants and never create administrative access', () => {
  for (const {keys} of roleTemplates) {
    for (const key of keys) {
      assert.ok(keys.includes(key.split('.')[0]+'.view'))
      assert.doesNotMatch(key,/^(access|billing|operators|storage|logs)\./)
    }
  }
})
