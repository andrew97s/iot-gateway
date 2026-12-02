/**
 * 网关业务页面共用的常量与小工具。
 * 首页 / 设备 / 插件 / 消息日志都从这里取，避免各页面各写一份映射后互相不一致。
 */

/** 统一消息类型：label 用于文案，color 用于图表，cls 对应 .gw-tag 的颜色修饰类 */
export const MSG_TYPE_META = {
  alarm: { label: '告警', color: '#dc2626', cls: 'red' },
  telemetry: { label: '监测', color: '#2563eb', cls: 'blue' },
  business: { label: '业务', color: '#0f766e', cls: 'cyan' },
  device_add: { label: '设备新增', color: '#16a34a', cls: 'green' },
  device_upd: { label: '设备更新', color: '#0891b2', cls: 'cyan' },
  device_del: { label: '设备删除', color: '#64748b', cls: 'gray' },
  device_online: { label: '设备上线', color: '#65a30d', cls: 'green' },
  device_offline: { label: '设备离线', color: '#d97706', cls: 'orange' },
  control: { label: '反控指令', color: '#7c3aed', cls: 'purple' },
  event: { label: '事件', color: '#0d9488', cls: 'cyan' },
  heartbeat: { label: '心跳', color: '#94a3b8', cls: 'gray' }
}

export const MSG_TYPE_OPTIONS = Object.entries(MSG_TYPE_META)
  .filter(([value]) => value !== 'heartbeat' && value !== 'event')
  .map(([value, meta]) => ({ value, label: meta.label }))

export function msgTypeLabel(type) {
  return MSG_TYPE_META[type]?.label || type || '未知'
}
export function msgTypeColor(type) {
  return MSG_TYPE_META[type]?.color || '#94a3b8'
}
export function msgTypeClass(type) {
  return MSG_TYPE_META[type]?.cls || ''
}

/**
 * 一条接入消息的 type 可能是逗号拼接的多个类型（如 "alarm,alarm,device_upd"），
 * 归并为 [{ type, count }]，保持首次出现的顺序。
 */
export function groupMsgTypes(type) {
  const counts = new Map()
  String(type || '')
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
    .forEach((item) => counts.set(item, (counts.get(item) || 0) + 1))
  return Array.from(counts, ([t, count]) => ({ type: t, count }))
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
