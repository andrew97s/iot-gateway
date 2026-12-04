import request from '@/utils/request'

/** 插件下拉列表（设备、消息等页面筛选用） */
export function selectPlatform(query) {
  return request({
    url: '/sys/plugin/select',
    method: 'get',
    params: query
  })
}
