export function recoveryMetrics(row) {
  const total = row.cells.reduce((sum, cell) => sum + (cell.future ? 0 : Number(cell.revenueMinor ?? 0)), 0)
  const spend = Number(row.spendMinor)
  if (row.spendRecorded === false || !(spend > 0)) {
    return { total, percent: '—', progress: null, covered: false }
  }
  const rate = total * 100 / spend
  const covered = total >= spend
  const percent = !covered && rate.toFixed(2) === '100.00' ? '>99.99%' : rate.toFixed(2) + '%'
  return { total, percent, progress: Math.min(100, rate), covered }
}
