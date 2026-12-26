import { computed, ref, watch } from 'vue'
// 对已完整加载的编辑列表分页；后台 SQL 分页的订单/统计不使用此辅助函数。
export function usePagination(source, initialSize=20) {
  const page=ref(1),size=ref(initialSize)
  const total=computed(()=>source.value?.length||0)
  const items=computed(()=>(source.value||[]).slice((page.value-1)*size.value,page.value*size.value))
  watch(size,()=>page.value=1)
  watch(total,()=>page.value=Math.min(page.value,Math.max(1,Math.ceil(total.value/size.value))))
  return {page,size,total,items}
}
