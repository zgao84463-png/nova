// Limit the locked area to leave room for at least one normal column.
export const pinnedWidth = 180
export function restoreColumns(columns, saved) {
  const remaining = new Map(columns.map(c => [c.key, { key:c.key, visible:c.default!==false, pinned:!!c.pinned }]))
  const restored = []
  for (const item of Array.isArray(saved) ? saved : []) {
    if (!item || !remaining.has(item.key)) continue
    restored.push({ key:item.key, visible:item.visible!==false, pinned:!!item.pinned })
    remaining.delete(item.key)
  }
  // Place a newly introduced metric next to its anchor only on first use.
  for (const item of remaining.values()) {
    const after = columns.find(c=>c.key===item.key)?.after
    const index = after ? restored.findIndex(c=>c.key===after) : -1
    if (index<0) restored.push(item)
    else restored.splice(index+1,0,item)
  }
  if (restored.length && !restored.some(c=>c.visible)) restored[0].visible=true
  return restored
}

export function reportColumns(columns, preferences, width) {
  const available = new Map(columns.map(c=>[c.key,c]))
  const visible = preferences.filter(p=>p.visible && available.has(p.key))
    .sort((a,b)=>Number(b.pinned)-Number(a.pinned))
  const capacity = Math.floor((width-220)/pinnedWidth)
  return visible.map((pref,i)=>{
    const fixed = pref.pinned && i<capacity
    return { ...available.get(pref.key), ...pref, fixed,
      style: fixed ? {left:i*pinnedWidth+'px',width:pinnedWidth+'px',minWidth:pinnedWidth+'px',maxWidth:pinnedWidth+'px'} : undefined }
  })
}

const collator = new Intl.Collator('zh-CN',{numeric:true})
export function sortReportRows(rows,col,descending) {
  if (!col || col.sortable===false) return rows
  const entries = rows.map(row=>({row, value:col.value ? col.value(row) : row[col.key]}))
  entries.sort(({value:a},{value:b})=>{
    if (a==null) return b==null ? 0 : 1
    if (b==null) return -1
    const diff = typeof a==='number' && typeof b==='number' ? a-b : collator.compare(String(a),String(b))
    return descending ? -diff : diff
  })
  return entries.map(item=>item.row)
}
