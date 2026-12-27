// 复用投流报表的带 BOM 导出，并保护可能被当作公式的文本。
export function csvText(rows) {
  const escape=value=>{
    const text=String(value ?? '')
    return '"' + (/^(?:[\t\r\n]|\s*[=+@-])/.test(text) ? "'" : '') + text.replaceAll('"','""') + '"'
  }
  return '\uFEFF'+rows.map(row=>row.map(escape).join(',')).join('\r\n')
}
export function downloadCsv(rows,name) {
  const url=URL.createObjectURL(new Blob([csvText(rows)],{type:'text/csv;charset=utf-8'}))
  const a=document.createElement('a')
  a.href=url; a.download=name; a.click()
  setTimeout(()=>URL.revokeObjectURL(url),1000)
}
