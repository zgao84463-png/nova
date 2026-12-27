// Persist only changed rows. Amounts in the snapshot are integer cents,
// including zero. A missing amount is a different version from a recorded zero.
export const accountKey = id => String(id).trim().toLowerCase()
export const rowAccountKey = row => accountKey(row.originalAccountId || row.accountId)
export const cents = value => Math.round(Number(value || 0) * 100)
export const amountInput = value => (Number(value) / 100).toFixed(2)
export const blankAccount = () => ({ accountId: '', originalAccountId: '', total: '', previousTotal: '' })
export const blankDrama = () => ({ dramaId: '', accountId: '', amount: '', saved: false })
export const originalAccounts = entry => new Map(entry.accounts.map(a => [accountKey(a.accountId), a]))
export const accountDraft = a => ({
  ...blankAccount(), accountId: a.accountId, originalAccountId: a.accountId, total: amountInput(a.totalMinor)
})
export const dramaDraft = d => ({ ...d, amount: amountInput(d.amountMinor), saved: true })
const different = (value, minor) => value === '' || Number(value) !== Number(minor) / 100
export function spendChanges(accounts, dramas, original) {
  const edited = accounts.filter(a => {
    if (a.carried && a.total === '' && !a.correctPrevious) return false
    if (!a.originalAccountId) return !!a.accountId || a.total !== '' || a.previousTotal !== ''
    const before = original.get(rowAccountKey(a))
    return a.accountId !== a.originalAccountId || different(a.total, before.totalMinor) ||
      (a.correctPrevious && different(a.previousTotal, before.previousMinor)) ||
      (before.previousMinor == null && a.previousTotal !== '')
  })
  return {
    accounts: edited.map(a => {
      const before = original.get(rowAccountKey(a))
      const {carried, ...fields}=a
      return {
        ...fields, expectedTotalMinor: before?.totalMinor ?? before?.baselineMinor ?? null,
        expectedBaseline: before?.baselineMinor != null, expectedPreviousMinor: before?.previousMinor ?? null
      }
    }),
    dramas: dramas.filter(d => d.saved ? different(d.amount, d.amountMinor) : !!d.dramaId || d.amount !== '')
      .map(d => ({ dramaId: d.dramaId, accountId: d.accountId, amount: d.amount, expectedAmountMinor: d.amountMinor ?? null }))
  }
}

// A 409 never retries a write. Compare the attempted patch with a fresh read
// and let the editor decide what to retain before they submit again.
export function compareSpend(changes, latest) {
  const accounts = originalAccounts(latest)
  const conflicts = []
  for (const a of changes.accounts) {
    const current = accounts.get(rowAccountKey(a))
    const total = current?.totalMinor ?? current?.baselineMinor ?? null
    const previous = current?.previousMinor ?? null
    const key = a.originalAccountId || a.accountId
    const disappeared = !!a.originalAccountId && current?.totalMinor == null
    if (a.expectedTotalMinor !== total || a.expectedBaseline !== (current?.baselineMinor != null) || disappeared) {
      conflicts.push({ label: key + ' 当日累计', before: a.expectedTotalMinor, latest: total, mine: cents(a.total), disappeared })
    }
    if (a.expectedPreviousMinor !== previous) {
      conflicts.push({ label: key + ' 前一日累计', before: a.expectedPreviousMinor, latest: previous,
        mine: a.previousTotal === '' ? a.expectedPreviousMinor : cents(a.previousTotal) })
    }
  }
  for (const d of changes.dramas) {
    const current = latest.dramas.find(row => String(row.dramaId) === String(d.dramaId))
    if (d.expectedAmountMinor !== (current?.amountMinor ?? null) || (current && current.accountId !== d.accountId)) {
      conflicts.push({ label: '剧集 #' + d.dramaId, before: d.expectedAmountMinor, latest: current?.amountMinor ?? null, mine: cents(d.amount) })
    }
  }
  return conflicts
}

export function mergeSpend(entry, changes = { accounts: [], dramas: [] }) {
  const accounts = entry.accounts.filter(a => a.totalMinor != null).map(accountDraft)
  const dramas = entry.dramas.map(dramaDraft)
  for (const patch of changes.accounts) {
    const current = entry.accounts.find(a => accountKey(a.accountId) === rowAccountKey(patch))
    const saved = accounts.find(a => rowAccountKey(a) === rowAccountKey(patch))
    const row = saved || blankAccount()
    row.accountId = patch.accountId
    row.total = patch.total
    // If the previous day has since been entered, use that baseline. Only a
    // deliberate correction should edit an existing preceding day.
    row.correctPrevious = !!patch.correctPrevious && current?.previousMinor != null
    row.previousTotal = row.correctPrevious || current?.previousMinor == null ? patch.previousTotal : ''
    if (!saved) accounts.push(row)
  }
  for (const patch of changes.dramas) {
    const saved = dramas.find(d => String(d.dramaId) === String(patch.dramaId))
    if (saved) saved.amount = patch.amount
    else dramas.push({ ...blankDrama(), dramaId: patch.dramaId, amount: patch.amount })
  }
  if (!accounts.length) accounts.push(blankAccount())
  if (!dramas.length) dramas.push(blankDrama())
  return { accounts, dramas }
}

// Only the immediately preceding day is eligible. Older values require explicit review.
export function priorAccounts(known, rows, history) {
  const seen=new Set(rows.flatMap(row=>[accountKey(row.accountId),rowAccountKey(row)]))
  const allowed=new Set(history.map(accountKey))
  return [...known.values()].filter(row=>row.totalMinor==null && row.previousMinor!=null &&
    allowed.has(accountKey(row.accountId)) && !seen.has(accountKey(row.accountId)))
}
export function carryAccounts(rows, selected) {
  const keep=rows.filter(row=>row.originalAccountId || row.accountId || row.total!=='' || row.previousTotal!=='')
  const additions=selected.map(row=>({...blankAccount(),accountId:row.accountId,carried:true}))
  return [...keep,...additions]
}
export function dailyDelta(row, previous) {
  if(!row.accountId || row.total==='' || previous==null) return null
  return cents(row.total)-previous
}
