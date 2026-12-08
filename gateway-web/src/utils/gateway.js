import { getBaseApi } from './index'

/**
 * 网关业务页面共用的常量与小工具。
 * 首页 / 设备 / 插件 / 消息日志都从这里取，避免各页面各写一份映射后互相不一致。
 */

/**
 * 消息类型与库里、信封里一致：alarm、device_add 这种字符串。
 * 数字 1–10 只用于识别还没改过来的旧数据。
 */
export const MSG_TYPE_META = {
  alarm: { label: '告警', color: '#dc2626', cls: 'red' },
  telemetry: { label: '监测', color: '#2563eb', cls: 'blue' },
  business: { label: '业务', color: '#0f766e', cls: 'cyan' },
  control: { label: '反控指令', color: '#7c3aed', cls: 'purple' },
  device_add: { label: '设备新增', color: '#16a34a', cls: 'green' },
  device_upd: { label: '设备更新', color: '#0891b2', cls: 'cyan' },
  device_del: { label: '设备删除', color: '#64748b', cls: 'gray' },
  device_online: { label: '设备上线', color: '#65a30d', cls: 'green' },
  device_offline: { label: '设备离线', color: '#d97706', cls: 'orange' },
  event: { label: '事件', color: '#0d9488', cls: 'cyan' }
}

const MSG_TYPE_BY_LEGACY_CODE = {
  1: 'alarm',
  2: 'telemetry',
  3: 'business',
  4: 'control',
  5: 'device_add',
  6: 'device_upd',
  7: 'device_del',
  8: 'device_online',
  9: 'device_offline',
  10: 'event'
}

export const MSG_TYPE_OPTIONS = Object.entries(MSG_TYPE_META)
  .filter(([name]) => name !== 'event')
  .map(([name, meta]) => ({ value: name, label: meta.label }))

/** 类型名、别名、历史数字都解析成信封类型名；解析不到返回 undefined */
export function msgTypeName(type) {
  if (type == null || type === '') return undefined
  const text = String(type).trim().split(',')[0].trim()
  if (MSG_TYPE_META[text]) return text
  if (text === 'monitor') return 'telemetry'
  if (text === 'register' || text === 'register-camera') return 'device_add'
  if (text === 'device') return 'device_upd'
  return MSG_TYPE_BY_LEGACY_CODE[text]
}

export function msgTypeLabel(type) {
  const name = msgTypeName(type)
  return (name && MSG_TYPE_META[name]?.label) || type || '未知'
}
export function msgTypeColor(type) {
  const name = msgTypeName(type)
  return (name && MSG_TYPE_META[name]?.color) || '#94a3b8'
}
export function msgTypeClass(type) {
  const name = msgTypeName(type)
  return (name && MSG_TYPE_META[name]?.cls) || ''
}

/** 一行一个类型。历史逗号拼接仍能拆开展示。 */
export function groupMsgTypes(type) {
  const counts = new Map()
  String(type ?? '')
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
    .forEach((item) => {
      const name = msgTypeName(item)
      const key = name || item
      counts.set(key, (counts.get(key) || 0) + 1)
    })
  return Array.from(counts, ([t, count]) => ({ type: t, count }))
}

/** 推送状态：0 未推送，1 成功，2 失败，3 部分失败 */
export const SEND_UNSENT = 0
export const SEND_SUCCESS = 1
export const SEND_FAILED = 2
export const SEND_PART_FAILED = 3

export function isSendSent(status) {
  return status === SEND_SUCCESS || status === '1' || status === 'sent'
}
export function isSendFailed(status) {
  return status === SEND_FAILED || status === '2' || status === 'failed'
}
export function isSendPartFailed(status) {
  return status === SEND_PART_FAILED || status === '3'
}
export function isSendUnsent(status) {
  return status == null || status === '' || status === SEND_UNSENT || status === '0' || status === 'unsent' || status === 'pending'
}
export function sendStatusText(status) {
  if (isSendSent(status)) return '已推送'
  if (isSendPartFailed(status)) return '部分失败'
  if (isSendFailed(status)) return '推送失败'
  return '未推送'
}
export function sendStatusClass(status) {
  if (isSendSent(status)) return 'ok'
  if (isSendPartFailed(status)) return 'warn'
  if (isSendFailed(status)) return 'err'
  return 'off'
}

/** 告警类别（za_alarm_type.type）：1 火警 / 2 预警 / 3 故障 / 4 事件 */
export const ALARM_CATEGORY_META = {
  1: { label: '火警', tag: 'danger' },
  2: { label: '预警', tag: 'warning' },
  3: { label: '故障', tag: 'primary' },
  4: { label: '事件', tag: 'info' }
}
export const ALARM_CATEGORY_OPTIONS = Object.entries(ALARM_CATEGORY_META).map(([value, meta]) => ({
  value: Number(value),
  label: meta.label
}))
export function alarmCategoryLabel(category) {
  return ALARM_CATEGORY_META[category]?.label || '未分类'
}
export function alarmCategoryTag(category) {
  return ALARM_CATEGORY_META[category]?.tag || 'info'
}

/** 上级平台推送方式 */
export const PUSH_TYPE_LABELS = { url: 'HTTP', redis: 'Redis', mq: 'MQ', kafka: 'Kafka', mqtt: 'MQTT', unknown: '未知' }
export function pushTypeLabel(type) {
  return PUSH_TYPE_LABELS[type] || type || '-'
}

/** 插件运行状态 */
export const PLUGIN_STATE_META = {
  running: { label: '运行中', badge: 'ok' },
  abnormal: { label: '异常', badge: 'err' },
  stopped: { label: '已停止', badge: 'off' },
  installed: { label: '已安装', badge: 'info' }
}
export function pluginStateLabel(state) {
  return PLUGIN_STATE_META[state]?.label || state || '未知'
}
export function pluginStateBadge(state) {
  return PLUGIN_STATE_META[state]?.badge || 'off'
}

/** 千分位数字，空值按 0 */
export function fmtNumber(value) {
  return Number(value || 0).toLocaleString('zh-CN')
}

/** 任意值转成便于阅读/复制的 JSON 文本；不是合法 JSON 的字符串原样返回 */
export function toPrettyJson(value) {
  if (value == null || value === '') return ''
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2)
    } catch {
      return value
    }
  }
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

/** JSON 字符串转对象；失败时把原文放进 { raw } 里，保证 JSON 查看器始终有东西可渲染 */
export function parseJsonLoose(value) {
  if (value == null || value === '') return {}
  if (typeof value === 'object') return value
  try {
    return JSON.parse(value)
  } catch {
    return { raw: String(value) }
  }
}

/**
 * 复制文本。网关常通过 http://IP 访问，非安全上下文下 navigator.clipboard 不可用，
 * 因此保留 execCommand 兜底。返回是否复制成功。
 */
export async function copyText(text) {
  if (!text) return false
  try {
    if (navigator.clipboard?.writeText && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    /* 退回 execCommand */
  }
  const ta = document.createElement('textarea')
  ta.value = text
  ta.setAttribute('readonly', '')
  ta.style.position = 'fixed'
  ta.style.left = '-9999px'
  document.body.appendChild(ta)
  ta.select()
  let ok = false
  try {
    ok = document.execCommand('copy')
  } catch {
    ok = false
  }
  document.body.removeChild(ta)
  return ok
}

/** 从报文对象里收集 picUrl。多个地址用逗号分隔，统一报文和原始报文都扫。 */
export function collectPicUrls(...sources) {
  const found = []
  const visit = (node, seen) => {
    if (node == null || typeof node !== 'object') return
    if (seen.has(node)) return
    seen.add(node)
    if (Array.isArray(node)) {
      node.forEach((item) => visit(item, seen))
      return
    }
    if (typeof node.picUrl === 'string') {
      node.picUrl.split(',').forEach((part) => {
        const url = part.trim()
        if (url) found.push(url)
      })
    }
    Object.values(node).forEach((value) => visit(value, seen))
  }
  sources.forEach((source) => visit(source, new Set()))
  return [...new Set(found)]
}

/** 转成浏览器能打开的地址。http(s)、data URL 和 /profile 路径可预览，本地 file: 不行。 */
export function resolvePicSrc(url) {
  if (!url || typeof url !== 'string') return ''
  const value = url.trim()
  if (!value || /^file:/i.test(value)) return ''
  if (/^(https?:|data:image\/)/i.test(value)) return value
  if (value.startsWith('/')) return getBaseApi() + value
  return ''
}

export function previewPicSrcs(...sources) {
  return collectPicUrls(...sources).map(resolvePicSrc).filter(Boolean)
}
