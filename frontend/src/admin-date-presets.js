// All calculations operate on the business day supplied by adminDay(), never browser midnight.
export function datePresets(day, single=false, calendarOnly=false) {
  const epoch = Date.parse(day+'T00:00:00Z')
  const date = new Date(epoch)
  const shift = days => new Date(epoch + days*86400000).toISOString().slice(0,10)
  const basic = [['今天',day,day],['昨天',shift(-1),shift(-1)]]
  if (single) return basic
  const first = day.slice(0,8)+'01'
  const previousEnd = shift(-date.getUTCDate())
  return [
    ...(calendarOnly ? [] : [...basic,['近 7 天',shift(-6),day],['近 30 天',shift(-29),day]]),
    ['本周',shift(-((date.getUTCDay()+6)%7)),day],
    ['本月',first,day],
    ['上月',previousEnd.slice(0,8)+'01',previousEnd],
  ]
}
