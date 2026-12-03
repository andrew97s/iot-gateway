/**
 * 网关业务页面共用的常量与小工具。
 * 首页 / 设备 / 插件 / 消息日志都从这里取，避免各页面各写一份映射后互相不一致。
 */

/**
 * 消息表类型编码。信封里仍是字符串，库里和接口上是数字。
 * 1 设备新增 2 设备更新 3 设备删除 4 上线 5 离线 6 告警 7 监测 8 反控 9 业务 10 事件
 */
export const MSG_TYPE_META = {
  1: { name: 'device_add', label: '设备新增', color: '#16a34a', cls: 'green' },
  2: { name: 'device_upd', label: '设备更新', color: '#0891b2', cls: 'cyan' },
  3: { name: 'device_del', label: '设备删除', color: '#64748b', cls: 'gray' },
  4: { name: 'device_online', label: '设备上线', color: '#65a30d', cls: 'green' },
  5: { name: 'device_offline', label: '设备离线', color: '#d97706', cls: 'orange' },
  6: { name: 'alarm', label: '告警', color: '#dc2626', cls: 'red' },
  7: { name: 'telemetry', label: '监测', color: '#2563eb', cls: 'blue' },
  8: { name: 'control', label: '反控指令', color: '#7c3aed', cls: 'purple' },
  9: { name: 'business', label: '业务', color: '#0f766e', cls: 'cyan' },
  10: { name: 'event', label: '事件', color: '#0d9488', cls: 'cyan' }
}

const MSG_TYPE_BY_NAME = Object.fromEntries(
  Object.entries(MSG_TYPE_META).map(([code, meta]) => [meta.name, Number(code)])
)

export const MSG_TYPE_OPTIONS = Object.entries(MSG_TYPE_META)
  .filter(([, meta]) => meta.name !== 'event')
  .map(([code, meta]) => ({ value: Number(code), label: meta.label }))

/** 数字、数字字符串、历史类型名都解析成编码；解析不到返回 undefined */
export function msgTypeCode(type) {
  if (type == null || type === '') return undefined
  if (MSG_TYPE_META[type]) return Number(type)
  const text = String(type).trim().split(',')[0].trim()
  if (MSG_TYPE_BY_NAME[text] != null) return MSG_TYPE_BY_NAME[text]
  const code = Number(text)
  return MSG_TYPE_META[code] ? code : undefined
}

export function msgTypeLabel(type) {
  const code = msgTypeCode(type)
  return (code != null && MSG_TYPE_META[code]?.label) || type || '未知'
}
export function msgTypeColor(type) {
  const code = msgTypeCode(type)
  return (code != null && MSG_TYPE_META[code]?.color) || '#94a3b8'
}
export function msgTypeClass(type) {
  const code = msgTypeCode(type)
  return (code != null && MSG_TYPE_META[code]?.cls) || ''
}

/** 一行一个类型。历史逗号拼接仍能拆开展示。 */
export function groupMsgTypes(type) {
  const counts = new Map()
  String(type ?? '')
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
    .forEach((item) => {
      const code = msgTypeCode(item)
      const key = code != null ? code : item
      counts.set(key, (counts.get(key) || 0) + 1)
    })
  return Array.from(counts, ([t, count]) => ({ type: t, count }))
}

/** 推送状态：1 成功，2 失败，空为待同步 */
export const SEND_SENT = 1
export const SEND_FAILED = 2

export function isSendSent(status) {
  return status === SEND_SENT || status === '1' || status === 'sent'
}
export function isSendFailed(status) {
  return status === SEND_FAILED || status === '2' || status === 'failed'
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
