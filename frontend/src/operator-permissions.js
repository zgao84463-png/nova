import { inject } from 'vue'
export function useOperatorPermission() { return inject('operatorPermission', () => true) }
