import request from '@/utils/request'

// ==================== 核心参数 ====================

// 查询网关核心参数
export function getCoreParams() {
  return request({
    url: '/sys/setting/params',
    method: 'get'
  })
}

// 保存网关核心参数
export function saveCoreParams(data) {
  return request({
    url: '/sys/setting/params',
    method: 'put',
    data
  })
}

// ==================== 系统时间 ====================

// 查询网关宿主机当前时间
export function getSystemTime() {
  return request({
    url: '/sys/time',
    method: 'get'
  })
}

// 设置网关宿主机系统时间：{ timestamp } 按时间戳，或 { datetime } 按网关时区
export function setSystemTime(data) {
  return request({
    url: '/sys/time',
    method: 'put',
    data
  })
}

// 开启或关闭 NTP 自动校时：{ enabled, server }
export function setNtp(data) {
  return request({
    url: '/sys/time/ntp',
    method: 'put',
    data
  })
}

// ==================== 网络 / IP ====================

// 枚举本机网卡
export function listNetworkInterfaces() {
  return request({
    url: '/sys/network/interfaces',
    method: 'get'
  })
}

// 查询网络配置意图
export function getNetworkConfig() {
  return request({
    url: '/sys/network/config',
    method: 'get'
  })
}

// 保存网络配置意图
export function saveNetworkConfig(data) {
  return request({
    url: '/sys/network/config',
    method: 'put',
    headers: { 'Content-Type': 'application/json' },
    data
  })
}
