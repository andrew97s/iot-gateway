<template>
  <div class="gw-page plugin-page">
    <div class="plugin-summary">
      <!-- 状态统计同时是快捷筛选：点一下只看该状态的插件 -->
      <div class="plugin-summary-chips">
        <button
          v-for="chip in summaryChips"
          class="sum-chip"
          :class="[chip.cls, { active: (filters.state || '') === chip.value }]"
          type="button"
          :key="chip.value || 'all'"
          @click="pickState(chip.value)"
        >
          {{ chip.label }} <b>{{ chip.count }}</b>
        </button>
      </div>
      <div class="plugin-summary-actions">
        <el-button icon="Plus" size="small" type="primary" v-hasPermi="['sys:platform:add']" @click="openInstall">创建实例</el-button>
      </div>
    </div>

    <div class="gw-card">
      <div class="gw-card-body gw-filter-bar">
        <el-input
          v-model="filters.keyword"
          clearable
          placeholder="插件名称 / 厂商"
          style="width: 200px"
          @clear="handleQuery"
          @keyup.enter="handleQuery"
        />
<!--        <el-select-v2 v-model="filters.state" clearable :options="STATE_OPTIONS" placeholder="全部状态" style="width: 130px" @change="handleQuery" />-->
<!--        <el-select-v2-->
<!--          v-model="filters.protocol"-->
<!--          clearable-->
<!--          :options="protocolSelectOptions"-->
<!--          placeholder="全部协议"-->
<!--          style="width: 120px"-->
<!--          @change="handleQuery"-->
<!--        />-->
        <el-button icon="Search" type="primary" @click="handleQuery">查询</el-button>
        <el-button icon="Refresh" :loading="loading" @click="loadList">刷新</el-button>
        <p class="gw-filter-note">插件是厂商接入的最小单元；版本、厂商、协议和配置表单保存在平台记录上，启停后热生效</p>
      </div>
    </div>

    <!-- 卡片栅格直接铺在灰底上，与原型一致（不加白色容器） -->
    <div class="plugin-list">
      <div class="gw-plugin-grid" v-loading="loading">
        <el-empty :description="emptyText" style="grid-column: 1 / -1" v-if="!loading && instances.length === 0">
          <el-button @click="resetFilters" v-if="hasFilter">查看全部插件</el-button>
        </el-empty>
        <div
          v-for="row in pagedInstances"
          class="gw-plugin-card"
          :class="{ 'is-error': row.state === 'abnormal', 'is-disabled': row.state === 'stopped' || row.state === 'installed' }"
          :key="row.instanceId || `installed-${row.pluginId}`"
        >
          <div class="pc-head">
            <div class="pc-ico" :style="{ background: pluginColor(row.pluginId) }">{{ pluginInitials(row.pluginId) }}</div>
            <div class="pc-main">
              <div class="pc-title-row">
                <b class="pc-name" :title="row.name">{{ row.name }}</b>
                <span class="gw-badge" :class="badgeClass(row.state)">{{ stateLabel(row.state) }}</span>
              </div>
              <div class="pc-meta gw-muted gw-small">
                <span class="gw-tag">{{ row.protocol || row.pluginId }}</span>
                <span class="gw-tag">v{{ row.version || '—' }}</span>
                <span v-if="row.instanceId">· 实例 {{ row.instanceId }}</span>
                <span v-else>· 尚未创建实例</span>
                <span v-if="capsText(row)">· 能力：{{ capsText(row) }}</span>
                <span v-if="row.state === 'abnormal' && row.restartCount">· 已自动重启 {{ row.restartCount }} 次</span>
              </div>
              <div class="pc-health err" v-if="row.state === 'abnormal'">
                {{ row.healthReason || '健康检查失败' }}
                <span v-if="row.nextRestartTime"> · 下次重试 {{ formatTime(row.nextRestartTime) }}</span>
                <span v-if="row.consecutiveFailures"> · 连续失败 {{ row.consecutiveFailures }} 次</span>
              </div>
            </div>
          </div>
          <div class="pc-stats">
            <div>
              <el-tooltip content="总共接入的设备数量" placement="top">
                <div class="v">{{ fmt(row.deviceCount) }}</div>
              </el-tooltip>
              <div class="k">接入设备</div>
            </div>
            <div>
              <el-tooltip content="今日接入的消息数量" placement="top">
                <div class="v">{{ fmt(row.todayMsgCount) }}</div>
              </el-tooltip>
              <div class="k">今日消息</div>
            </div>
            <div>
              <el-tooltip content="今日同步失败的消息数量" placement="top">
                <div class="v" :style="{ color: failColor(row) }">
                  {{ (row.state === 'stopped' || row.state === 'installed') && !row.todayMsgCount ? '—' : fmt(row.todayFailCount || row.errCount) }}
                </div>
              </el-tooltip>
              <div class="k">今日失败</div>
            </div>
            <div>
              <el-tooltip content="今日出现的异常数量" placement="top">
                <div class="v" :style="{ color: errorColor(row) }">
                  {{ (row.state === 'stopped' || row.state === 'installed') && !row.todayMsgCount ? '—' : fmt(row.todayErrorCount) }}
                </div>
              </el-tooltip>
              <div class="k">今日异常</div>
            </div>
          </div>
          <div class="pc-foot">
            <template v-if="row.state === 'installed'">
              <el-button size="small" type="primary" v-hasPermi="['sys:platform:add']" @click="openInstallFor(row)">创建实例</el-button>
            </template>
            <template v-else>
              <el-button size="small" @click="openDrawer(row)">统计/日志</el-button>
              <el-button size="small" v-hasPermi="['sys:platform:edit']" @click="openConfig(row)">配置</el-button>
            </template>
            <template v-if="row.state === 'running'">
              <el-button :loading="busy[row.instanceId + '-sync']" size="small" v-hasPermi="['sys:platform:edit']" @click="doSyncDevices(row)">同步设备</el-button>
              <el-button :loading="busy[row.instanceId]" plain size="small" type="danger" @click="doStop(row)">停止</el-button>
            </template>
            <template v-else-if="row.state === 'abnormal'">
              <el-button :loading="busy[row.instanceId]" size="small" type="primary" @click="doRestart(row)">重启</el-button>
              <el-button :loading="busy[row.instanceId]" plain size="small" type="danger" @click="doStop(row)">停止</el-button>
            </template>
            <template v-else-if="row.state === 'stopped'">
              <el-button :loading="busy[row.instanceId]" size="small" type="primary" @click="doStart(row)">启动</el-button>
              <el-button plain size="small" type="danger" v-hasPermi="['sys:platform:remove']" @click="doUninstall(row)">卸载</el-button>
            </template>
          </div>
        </div>
      </div>
      <div class="plugin-pager" v-show="instances.length > 0">
        <pagination v-model:limit="queryParams.pageSize" v-model:page="queryParams.pageNum" :page-sizes="[9, 18, 36]" :total="instances.length" />
      </div>
    </div>

    <!-- 创建实例：从类型目录选择 -->
    <el-dialog custom-class="plugin-config-dialog" v-model="installOpen" append-to-body destroy-on-close title="创建插件实例" width="880px">
      <div class="install-scroll" @scroll.passive="onInstallScroll">
      <el-form class="install-grid" label-position="top" :model="installForm" :rules="installRules" ref="installRef">
        <el-form-item label="插件类型" prop="pluginId">
          <el-select-v2
            v-model="installForm.pluginId"
            filterable
            :options="runnableTypeOptions"
            placeholder="选择已注册的可运行插件"
            style="width: 100%"
            :teleported="false"
            @change="onTypePicked"
          >
            <template #default="{ item }">
              <span>{{ item.name }}</span>
              <span class="gw-muted gw-small" style="float: right">{{ item.protocol }} · v{{ item.version }}</span>
            </template>
          </el-select-v2>
        </el-form-item>
        <el-form-item label="编码" prop="code">
          <el-input v-model="installForm.code" disabled placeholder="与插件类型一致" />
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input v-model="installForm.name" maxlength="50" />
        </el-form-item>
        <el-form-item label="协议版本">
          <el-input v-model="installForm.version" maxlength="200" placeholder="version" />
        </el-form-item>
        <el-form-item label="对接厂商">
          <el-input v-model="installForm.vendor" maxlength="200" placeholder="vendor" />
        </el-form-item>
        <el-form-item label="对接协议">
          <el-select v-model="installForm.protocol" clearable filterable placeholder="选择对接协议" style="width: 100%" :teleported="false">
            <el-option v-for="item in installProtocolOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="插件能力">
          <el-select
            v-model="installForm.capabilityList"
            collapse-tags
            collapse-tags-tooltip
            multiple
            placeholder="选择插件能力"
            style="width: 100%"
            :teleported="false"
          >
            <el-option v-for="item in CAPABILITY_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <div class="gw-field-hint" v-if="capabilityText">保存为 {{ capabilityText }}</div>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="installForm.status" active-text="创建后启动" active-value="1" inactive-text="停用" inactive-value="0" />
        </el-form-item>
        <el-form-item class="full" label="配置参数 schema">
          <div class="schema-builder">
            <div class="schema-list">
            <div v-for="(row, index) in installForm.schemaRows" class="schema-item" :key="index">
              <div class="schema-item-head">
                <b>参数 {{ index + 1 }}</b>
                <el-button link type="danger" @click="removeSchemaRow(index)">删除</el-button>
              </div>
              <div class="schema-fields">
                <div class="schema-field">
                  <span>参数类型</span>
                  <el-select v-model="row.type" :teleported="false" @change="onSchemaTypeChange(row)">
                    <el-option v-for="item in SCHEMA_TYPE_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
                  </el-select>
                </div>
                <div class="schema-field">
                  <span>参数编码</span>
                  <el-input v-model="row.code" placeholder="如 ip" />
                </div>
                <div class="schema-field">
                  <span>参数名称</span>
                  <el-input v-model="row.name" placeholder="如 平台地址" />
                </div>
                <div class="schema-field">
                  <span>是否必填</span>
                  <div class="schema-required">
                    <el-switch v-model="row.required" />
                    <em>{{ row.required ? '必填' : '选填' }}</em>
                  </div>
                </div>
                <div class="schema-field span-2">
                  <span>参数说明</span>
                  <el-input v-model="row.desc" placeholder="选填，展示在配置项下方" />
                </div>
                <div class="schema-field span-2">
                  <span>参数默认值</span>
                  <el-switch v-model="row.default" active-text="开启" inactive-text="关闭" v-if="row.type === 'boolean'" />
                  <el-select v-model="row.default" clearable placeholder="从选项中选择" :teleported="false" v-else-if="row.type === 'options'">
                    <el-option v-for="item in optionChoices(row)" :key="item.value" :label="item.label" :value="item.value" />
                  </el-select>
                  <el-input v-model="row.default" placeholder="留空表示没有默认值" v-else />
                </div>
              </div>
              <div class="schema-options" v-if="row.type === 'options'">
                <div class="schema-options-head">
                  <b>选项</b>
                  <el-button link type="primary" @click="addSchemaOption(row)">添加选项</el-button>
                </div>
                <div v-for="(opt, optIndex) in row.options" class="schema-option" :key="optIndex">
                  <div class="schema-field">
                    <span>显示名</span>
                    <el-input v-model="opt.label" placeholder="如 HTTP" />
                  </div>
                  <div class="schema-field">
                    <span>选项值</span>
                    <el-input v-model="opt.value" placeholder="如 http" />
                  </div>
                  <el-button link type="danger" @click="removeSchemaOption(row, optIndex)">删除</el-button>
                </div>
              </div>
            </div>
            </div>
            <el-button @click="addSchemaRow">添加参数</el-button>
            <div class="schema-error" v-if="schemaPreviewError">{{ schemaPreviewError }}</div>
            <pre class="schema-preview" v-if="schemaPreview">{{ schemaPreview }}</pre>
          </div>
        </el-form-item>
        <el-form-item class="full" label="配置" prop="config">
          <el-input v-model="installForm.config" :autosize="{ minRows: 3, maxRows: 8 }" class="gw-mono" placeholder='JSON 对象，地址和端口写在这里，如 {"ip":"","port":80}' type="textarea" />
        </el-form-item>
        <el-form-item class="full" label="备注">
          <el-input v-model="installForm.remark" maxlength="255" :rows="2" type="textarea" />
        </el-form-item>
      </el-form>
      </div>
      <template #footer>
        <el-button @click="installOpen = false">取消</el-button>
        <el-button :loading="installing" type="primary" @click="submitInstall">创建</el-button>
      </template>
    </el-dialog>

    <!-- 配置 -->
    <el-dialog v-model="cfgOpen" append-to-body destroy-on-close :title="cfgTitle" width="720px">
      <p class="cfg-hint">表单由平台记录上的配置参数 schema 渲染；保存后热生效（运行中实例将自动重载）。</p>
      <el-form class="cfg-form" label-position="top" :model="cfgForm" ref="cfgFormRef">
        <div class="cfg-grid">
          <el-form-item
            v-for="field in schemaFields"
            :label="field.name"
            :prop="['config', field.code]"
            :required="!!field.required"
            :rules="fieldRules(field)"
            :key="field.code"
          >
            <el-select-v2
              v-model="cfgForm.config[field.code]"
              clearable
              :options="field.options"
              style="width: 100%"
              v-if="field.type === 'select' || field.type === 'options'"
            />
            <el-switch v-model="cfgForm.config[field.code]" v-else-if="field.type === 'boolean'" />
            <el-input-number
              v-model="cfgForm.config[field.code]"
              controls-position="right"
              style="width: 100%"
              v-else-if="field.type === 'integer' || field.type === 'number'"
            />
            <el-input v-model="cfgForm.config[field.code]" show-password type="password" v-else-if="field.type === 'password'" />
            <el-input v-model="cfgForm.config[field.code]" :rows="3" type="textarea" v-else-if="field.type === 'textarea'" />
            <el-input v-model="cfgForm.config[field.code]" v-else />
            <div class="gw-field-hint" v-if="field.desc">{{ field.desc }}</div>
          </el-form-item>
          <el-form-item class="full" label="备注">
            <el-input v-model="cfgForm.remark" :rows="2" type="textarea" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-tooltip content="测试的是已保存并生效的配置；表单里的修改需先保存" placement="top">
          <el-button :loading="testing" @click="doTest">测试连接</el-button>
        </el-tooltip>
        <el-button @click="cfgOpen = false">取消</el-button>
        <el-button :loading="saving" type="primary" @click="saveConfig">保存并生效</el-button>
      </template>
    </el-dialog>

    <!-- 日志/统计 -->
    <el-drawer v-model="drawerOpen" class="plugin-drawer" destroy-on-close direction="rtl" size="700px" :title="drawerTitle">
      <div class="drawer-health" :class="'is-' + (drawerHealth.state || 'stopped')">
        <div class="drawer-health-head">
          <b>健康信息</b>
          <span class="gw-badge" :class="badgeClass(drawerHealth.state)">{{ stateLabel(drawerHealth.state) }}</span>
        </div>
        <p class="drawer-health-reason">{{ healthSummary }}</p>
        <div class="drawer-health-meta">
          <span>最近检查 {{ formatTime(drawerHealth.lastHealthCheckTime) }}</span>
          <span :class="{ err: drawerHealth.consecutiveFailures > 0 }">连续失败 {{ drawerHealth.consecutiveFailures || 0 }} 次</span>
          <span>自动重启 {{ drawerHealth.restartCount || 0 }} 次</span>
          <span v-if="drawerHealth.nextRestartTime">下次重试 {{ formatTime(drawerHealth.nextRestartTime) }}</span>
          <span v-else-if="drawerHealth.lastStartTime">最近启动 {{ formatTime(drawerHealth.lastStartTime) }}</span>
        </div>
      </div>
      <el-tabs v-model="drawerTab">
        <el-tab-pane label="消息统计" name="stats">
          <div v-loading="drawerStatsLoading">
            <div class="stat-row">
              <div class="mini-stat">
                <div class="label">累计接入消息</div>
                <div class="value">{{ fmt(drawerStats.total) }}</div>
              </div>
              <div class="mini-stat">
                <div class="label">今日接入消息</div>
                <div class="value">{{ fmt(drawerStats.todayTotal) }}</div>
              </div>
              <div class="mini-stat">
                <div class="label">今日转换失败</div>
                <div class="value" :style="{ color: drawerStats.todayFailed > 0 ? '#dc2626' : '#16a34a' }">{{ fmt(drawerStats.todayFailed) }}</div>
              </div>
            </div>
            <div class="gw-card mt16">
              <div class="gw-card-head"><h2>今日消息类型分布</h2></div>
              <div class="gw-card-body">
                <el-empty description="今日暂无消息" :image-size="60" v-if="typeDist.length === 0" />
                <div class="gw-hbar" v-else>
                  <div v-for="item in typeDist" class="row" :key="item.type">
                    <span>{{ typeLabel(item.type) }}</span>
                    <div class="bar-bg"><div class="bar" :style="{ width: item.percent + '%', background: typeColor(item.type) }" /></div>
                    <span class="num">{{ fmt(item.total) }}</span>
                  </div>
                </div>
              </div>
            </div>
            <div class="gw-card mt16">
              <div class="gw-card-head"><h2>近 24 小时消息量</h2></div>
              <div class="gw-card-body">
                <div class="trend-chart" ref="trendChartRef" v-show="hourlyTrend.length > 0" />
                <el-empty description="暂无趋势数据" :image-size="50" v-if="!drawerStatsLoading && hourlyTrend.length === 0" />
              </div>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane label="运行日志" name="logs">
          <div class="gw-filter-bar log-filter" style="margin-bottom: 12px">
            <el-select-v2 v-model="logType" :options="LOG_TYPE_OPTIONS" clearable placeholder="全部类型" style="width: 130px" />
            <el-input v-model="logKeyword" clearable placeholder="关键字过滤" style="flex: 1" />
            <el-button icon="Refresh" :loading="logLoading" size="small" @click="loadLogs(true)">刷新</el-button>
            <el-button :disabled="!displayLogs.length" icon="Download" size="small" @click="downloadLogs">下载日志</el-button>
          </div>
          <div class="gw-log-console" v-loading="logLoading" @scroll.passive="onLogScroll">
            <template v-if="displayLogs.length">
              <div v-for="(log, idx) in displayLogs" class="log-line" :key="log.id || idx">
                <span class="t">{{ log.time }}</span>
                <span :class="'lv-' + log.type.toLowerCase()">[{{ formatLogType(log.type) }}]</span>
                <span> {{ log.message }}</span>
              </div>
              <div class="log-more">{{ logLoadingMore ? '加载中...' : (logFinished ? '没有更多日志' : '向下滑动加载更多') }}</div>
            </template>
            <div class="empty-log" v-else>暂无运行日志</div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>
  </div>
</template>

<script setup name="Platform">
import * as echarts from 'echarts'
import {
  pluginSummary,
  listPluginTypes,
  listPluginInstances,
  createPluginInstance,
  updatePluginConfig,
  startPluginInstance,
  stopPluginInstance,
  syncPluginDevices,
  restartPluginInstance,
  uninstallPluginInstance,
  testPluginConnection,
  getPluginInstanceStats,
  getPluginInstanceLogs,
  getPluginInstance
} from '@/api/sys/plugin'
import {
  msgTypeLabel as typeLabel,
  msgTypeColor as typeColor,
  pluginStateLabel as stateLabel,
  pluginStateBadge as badgeClass,
  fmtNumber as fmt
} from '@/utils/gateway'

const { proxy } = getCurrentInstance()

const PLUGIN_COLORS = [
  'linear-gradient(135deg,#dc2626,#f97316)',
  'linear-gradient(135deg,#2563eb,#06b6d4)',
  'linear-gradient(135deg,#16a34a,#84cc16)',
  'linear-gradient(135deg,#7c3aed,#c084fc)',
  'linear-gradient(135deg,#64748b,#94a3b8)',
  'linear-gradient(135deg,#d97706,#facc15)'
]

const STATE_OPTIONS = [
  { value: 'running', label: '运行中' },
  { value: 'stopped', label: '已停止' },
  { value: 'installed', label: '已安装' },
  { value: 'abnormal', label: '异常' }
]
const LOG_LEVEL_OPTIONS = [
  { value: 'DEBUG', label: 'DEBUG' },
  { value: 'INFO', label: 'INFO' },
  { value: 'WARN', label: 'WARN' },
  { value: 'ERROR', label: 'ERROR' }
]
const LOG_TYPE_OPTIONS = [
  { value: '1', label: '插件启动' },
  { value: '2', label: '插件停止' },
  { value: '3', label: '参数更新' },
  { value: '4', label: '运行异常' }
]

const loading = ref(false)
const instances = ref([])
const summary = ref({ running: 0, stopped: 0, installed: 0, abnormal: 0, total: 0 })
const types = ref([])
// 默认只看运行中的插件；顶部的状态统计可一键切换
const filters = reactive({ keyword: '', state: 'running', protocol: undefined })
const queryParams = reactive({ pageNum: 1, pageSize: 9 })
const busy = ref({})
let listRequestId = 0

const summaryChips = computed(() => {
  const s = summary.value || {}
  return [
    { value: '', label: '全部', count: fmt(s.total), cls: '' },
    { value: 'running', label: '运行中', count: fmt(s.running), cls: 'ok' },
    { value: 'abnormal', label: '异常', count: fmt(s.abnormal), cls: Number(s.abnormal) > 0 ? 'err' : '' },
    { value: 'stopped', label: '已停止', count: fmt(s.stopped), cls: '' },
    { value: 'installed', label: '已安装', count: fmt(s.installed), cls: '' }
  ]
})
const hasFilter = computed(() => !!(filters.keyword || filters.state || filters.protocol))
const emptyText = computed(() => {
  if (!hasFilter.value) return '暂无插件，请先创建实例'
  if (filters.state && !filters.keyword && !filters.protocol) return `当前没有「${stateLabel(filters.state)}」的插件`
  return '没有符合条件的插件'
})
function pickState(state) {
  filters.state = state || undefined
  handleQuery()
}
function resetFilters() {
  Object.assign(filters, { keyword: '', state: undefined, protocol: undefined })
  handleQuery()
}

const PROTOCOL_OPTIONS = ['HTTP', 'Websocket', 'MQTT', 'TCP', 'UDP', 'ModbusTCP', '厂商SDK', '串口协议', 'GB28181', 'ONVIF']
const CAPABILITY_OPTIONS = [
  { value: 'alarm', label: '告警' },
  { value: 'monitor', label: '监测' },
  { value: 'device', label: '设备' },
  { value: 'control', label: '反控' },
  { value: 'business', label: '业务' }
]
const SCHEMA_TYPE_OPTIONS = [
  { value: 'string', label: '文本' },
  { value: 'password', label: '密码' },
  { value: 'textarea', label: '多行文本' },
  { value: 'integer', label: '整数' },
  { value: 'number', label: '数字' },
  { value: 'boolean', label: '开关' },
  { value: 'options', label: '选项' }
]
const installOpen = ref(false)
let installScrollTimer = 0
function onInstallScroll(event) {
  const el = event.currentTarget
  if (!el) return
  el.classList.add('is-scrolling')
  window.clearTimeout(installScrollTimer)
  installScrollTimer = window.setTimeout(() => el.classList.remove('is-scrolling'), 700)
}
const installing = ref(false)
function formatLogType(type) {
  for (let i = 0; i < LOG_TYPE_OPTIONS.length; i++) {
    let op = LOG_TYPE_OPTIONS[i]
    if (type && type === op.value) {
      return  op.label;
    }
  }
  return ''
}
function emptySchemaOption() {
  return { label: '', value: '' }
}
function emptySchemaRow() {
  return { type: 'string', code: '', name: '', desc: '', required: false, default: '', options: [emptySchemaOption()] }
}
function emptyInstallForm() {
  return {
    pluginId: undefined,
    code: '',
    name: '',
    version: '',
    vendor: '',
    protocol: '',
    capabilityList: [],
    schemaRows: [emptySchemaRow()],
    config: '',
    status: '0',
    remark: ''
  }
}
function splitCaps(value) {
  if (Array.isArray(value)) return value.map((item) => String(item).trim()).filter(Boolean)
  if (!value) return []
  return String(value)
    .split(/[,，/]/)
    .map((item) => item.trim())
    .filter(Boolean)
}
function joinCaps(selected) {
  const picked = new Set(selected || [])
  const ordered = CAPABILITY_OPTIONS.map((item) => item.value).filter((value) => picked.has(value))
  const extra = [...picked].filter((value) => !ordered.includes(value))
  return [...ordered, ...extra].join(',')
}
function schemaDefault(row) {
  if (row.type === 'boolean') return !!row.default
  const text = String(row.default ?? '').trim()
  if (!text) return undefined
  if (row.type === 'integer' && /^-?\d+$/.test(text)) return Number(text)
  if (row.type === 'number' && /^-?\d+(\.\d+)?$/.test(text)) return Number(text)
  return text
}
function schemaOptions(row) {
  return (row.options || [])
    .map((opt) => ({
      label: String(opt.label || '').trim(),
      value: String(opt.value || '').trim()
    }))
    .filter((opt) => opt.label || opt.value)
}
function schemaItems(rows) {
  return (rows || [])
    .map((row) => ({
      type: row.type || 'string',
      code: String(row.code || '').trim(),
      name: String(row.name || '').trim(),
      desc: String(row.desc || '').trim(),
      required: !!row.required,
      default: schemaDefault(row),
      options: schemaOptions(row)
    }))
    .filter((row) => row.code || row.name || row.desc || row.options.length || (row.type !== 'boolean' && row.default !== undefined))
}
function schemaError(rows) {
  const used = new Set()
  for (const row of schemaItems(rows)) {
    if (!row.code) return '请填写参数 code'
    if (used.has(row.code)) return `参数 code 重复：${row.code}`
    used.add(row.code)
    if (row.type !== 'options') continue
    if (!row.options.length) return `${row.code} 需要至少一个选项`
    const values = new Set()
    for (const opt of row.options) {
      if (!opt.value) return `${row.code} 的选项需要填写 value`
      if (values.has(opt.value)) return `${row.code} 的选项 value 重复：${opt.value}`
      values.add(opt.value)
    }
  }
  return ''
}
function buildSchemaJson(rows) {
  const items = schemaItems(rows)
  if (!items.length || schemaError(rows)) return ''
  return JSON.stringify(
    items.map((row) => {
      const item = {
        type: row.type,
        code: row.code,
        name: row.name || row.code,
        desc: row.desc,
        required: row.required
      }
      if (row.default !== undefined) item.default = row.default
      if (row.type === 'options') {
        item.options = row.options.map((opt) => ({ label: opt.label || opt.value, value: opt.value }))
      }
      return item
    }),
    null,
    2
  )
}
function optionChoices(row) {
  return schemaOptions(row).map((opt) => ({ value: opt.value, label: opt.label || opt.value })).filter((opt) => opt.value)
}
function onSchemaTypeChange(row) {
  if (row.type === 'boolean') row.default = false
  else if (typeof row.default === 'boolean') row.default = ''
  if (row.type === 'options' && (!row.options || !row.options.length)) row.options = [emptySchemaOption()]
}
function addSchemaOption(row) {
  row.options.push(emptySchemaOption())
}
function removeSchemaOption(row, index) {
  row.options.splice(index, 1)
  if (!row.options.length) addSchemaOption(row)
}
function jsonFieldRule(kind) {
  return {
    trigger: 'blur',
    validator: (rule, value, callback) => {
      const text = String(value || '').trim()
      if (!text) return callback()
      try {
        const parsed = JSON.parse(text)
        if (kind === 'object' && (parsed == null || Array.isArray(parsed) || typeof parsed !== 'object')) {
          return callback(new Error('配置必须是 JSON 对象'))
        }
        if (kind === 'array' && !Array.isArray(parsed)) {
          return callback(new Error('配置参数 schema 必须是 JSON 数组'))
        }
        callback()
      } catch {
        callback(new Error('JSON 格式不正确'))
      }
    }
  }
}
const installForm = ref(emptyInstallForm())
const installRules = {
  pluginId: [{ required: true, message: '请选择插件类型', trigger: 'change' }],
  code: [{ required: true, message: '请选择插件类型以生成编码', trigger: 'change' }],
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  config: [jsonFieldRule('object')]
}
const installProtocolOptions = computed(() => {
  const current = installForm.value.protocol
  const values = current && !PROTOCOL_OPTIONS.includes(current) ? [...PROTOCOL_OPTIONS, current] : PROTOCOL_OPTIONS
  return values.map((value) => ({ value, label: value }))
})
const capabilityText = computed(() => joinCaps(installForm.value.capabilityList))
const schemaPreview = computed(() => buildSchemaJson(installForm.value.schemaRows))
const schemaPreviewError = computed(() => schemaError(installForm.value.schemaRows))
const installRef = ref()


const cfgOpen = ref(false)
const cfgTitle = ref('')
const cfgForm = ref({ instanceId: '', ip: '', port: undefined, apis: '', remark: '', config: {} })
const schemaFields = ref([])
const cfgFormRef = ref()
let cfgSavedSnapshot = ''
const saving = ref(false)
const testing = ref(false)

const drawerOpen = ref(false)
const drawerTitle = ref('')
const drawerTab = ref('stats')
const drawerHealth = ref(emptyHealth())
const drawerStatsLoading = ref(false)
const drawerStats = ref({ total: 0, todayTotal: 0, todayFailed: 0 })
const typeDist = ref([])
const hourlyTrend = ref([])
const trendChartRef = ref(null)
let trendChart = null
const currentId = ref('')
const LOG_PAGE_SIZE = 40
const logLoading = ref(false)
const logLoadingMore = ref(false)
const logFinished = ref(false)
const logPage = ref(1)
const consoleLogs = ref([])
const logKeyword = ref('')
const logLevel = ref()
const logType = ref()
let logRequestSeq = 0
let logFilterTimer = 0
let openingLogs = false

const runnableTypeOptions = computed(() =>
  (types.value || []).map((t) => ({
    value: t.code,
    label: `${t.name}（${t.code}）`,
    name: t.name,
    protocol: t.protocol,
    version: t.version
  }))
)
const protocolOptions = computed(() => {
  const set = new Set()
  instances.value.forEach((r) => r.protocol && set.add(r.protocol))
  types.value.forEach((t) => t.protocol && set.add(t.protocol))
  return Array.from(set)
})
const protocolSelectOptions = computed(() => protocolOptions.value.map((p) => ({ value: p, label: p })))
const pagedInstances = computed(() => {
  const start = (queryParams.pageNum - 1) * queryParams.pageSize
  return (instances.value || []).slice(start, start + queryParams.pageSize)
})
/** 已按类型和关键字向后台分页，这里只展示已加载的行 */
const displayLogs = computed(() => consoleLogs.value || [])

function emptyHealth() {
  return {
    state: '',
    healthReason: '',
    connectionInfo: '',
    lastHealthCheckTime: null,
    consecutiveFailures: 0,
    restartCount: 0,
    nextRestartTime: null,
    lastStartTime: null,
    lastStopTime: null
  }
}
function fillHealth(source) {
  const s = source || {}
  drawerHealth.value = {
    state: s.state || '',
    healthReason: s.healthReason || '',
    connectionInfo: s.connectionInfo || '',
    lastHealthCheckTime: s.lastHealthCheckTime || null,
    consecutiveFailures: Number(s.consecutiveFailures || 0),
    restartCount: Number(s.restartCount || 0),
    nextRestartTime: s.nextRestartTime || null,
    lastStartTime: s.lastStartTime || null,
    lastStopTime: s.lastStopTime || null
  }
}
const healthSummary = computed(() => {
  const h = drawerHealth.value || {}
  return h.healthReason || h.connectionInfo || '暂无健康检查结果'
})

function formatTime(value) {
  return value ? new Date(value).toLocaleString('zh-CN') : '—'
}
function pluginInitials(code) {
  const clean = String(code || '').replace(/[^a-zA-Z0-9]/g, '')
  return (clean.slice(0, 2) || '?').toUpperCase()
}
function pluginColor(code) {
  let hash = 0
  const s = String(code || '')
  for (let i = 0; i < s.length; i++) hash = (hash * 31 + s.charCodeAt(i)) >>> 0
  return PLUGIN_COLORS[hash % PLUGIN_COLORS.length]
}
function capsText(row) {
  const caps = row.capabilities || []
  if (!caps.length) return ''
  const map = { alarm: '告警', monitor: '监测', telemetry: '监测', device: '设备', device_info: '设备', control: '反控' }
  return caps.map((c) => map[c] || c).join(' / ')
}
function failColor(row) {
  const n = Number(row.todayFailCount || row.errCount || 0)
  if ((row.state === 'stopped' || row.state === 'installed') && !row.todayMsgCount) return '#64748b'
  return n > 0 ? '#dc2626' : '#16a34a'
}
function errorColor(row) {
  const n = Number(row.todayErrorCount || 0)
  if ((row.state === 'stopped' || row.state === 'installed') && !row.todayMsgCount) return '#64748b'
  return n > 0 ? '#dc2626' : '#16a34a'
}
function setBusy(id, v) {
  busy.value = { ...busy.value, [id]: v }
}

function handleQuery() {
  queryParams.pageNum = 1
  loadList()
}

async function loadList() {
  const requestId = ++listRequestId
  loading.value = true
  try {
    const [sumRes, listRes, typeRes] = await Promise.all([
      pluginSummary().catch(() => ({ data: {} })),
      listPluginInstances({ keyword: (filters.keyword || '').trim(), state: filters.state, protocol: filters.protocol }),
      listPluginTypes().catch(() => ({ data: [] }))
    ])
    if (requestId !== listRequestId) return
    summary.value = sumRes.data || {}
    instances.value = listRes.data || []
    types.value = typeRes.data || []
    const maxPage = Math.max(1, Math.ceil(instances.value.length / queryParams.pageSize) || 1)
    if (queryParams.pageNum > maxPage) queryParams.pageNum = maxPage
  } catch {
    /* 错误提示由请求拦截器统一弹出，保留上一次的列表 */
  } finally {
    if (requestId === listRequestId) loading.value = false
  }
}

function openInstall() {
  installForm.value = emptyInstallForm()
  installOpen.value = true
  if (!types.value.length) listPluginTypes().then((r) => (types.value = r.data || []))
}
async function openInstallFor(row) {
  if (!types.value.length) {
    const res = await listPluginTypes()
    types.value = res.data || []
  }
  const type = types.value.find((x) => x.code === row.pluginId)
  installForm.value = {
    ...emptyInstallForm(),
    pluginId: row.pluginId,
    code: row.pluginId,
    name: row.name || type?.name || '',
    version: type?.version || '',
    vendor: type?.vendor || '',
    protocol: type?.protocol || '',
    capabilityList: splitCaps(type?.capabilities)
  }
  installOpen.value = true
}
function onTypePicked(code) {
  const t = types.value.find((x) => x.code === code)
  installForm.value.code = code
  if (t) {
    installForm.value.name = t.name || installForm.value.name
    installForm.value.version = t.version || ''
    installForm.value.vendor = t.vendor || ''
    installForm.value.protocol = t.protocol || ''
    installForm.value.capabilityList = splitCaps(t.capabilities)
  }
}
function addSchemaRow() {
  installForm.value.schemaRows.push(emptySchemaRow())
}
function removeSchemaRow(index) {
  installForm.value.schemaRows.splice(index, 1)
  if (!installForm.value.schemaRows.length) addSchemaRow()
}
function submitInstall() {
  installRef.value?.validate(async (ok) => {
    if (!ok) return
    const schemaMsg = schemaError(installForm.value.schemaRows)
    if (schemaMsg) {
      proxy.$modal.msgError(schemaMsg)
      return
    }
    installing.value = true
    try {
      const form = installForm.value
      await createPluginInstance({
        pluginId: form.pluginId,
        code: form.code,
        name: form.name,
        version: form.version || null,
        vendor: form.vendor || null,
        protocol: form.protocol || null,
        capabilities: joinCaps(form.capabilityList) || null,
        configSchema: buildSchemaJson(form.schemaRows) || null,
        config: form.config || null,
        status: form.status || '0',
        remark: form.remark || null
      })
      proxy.$modal.msgSuccess(form.status === '1' ? '实例已创建并启动' : '实例已创建，请配置后启动')
      installOpen.value = false
      await loadList()
    } finally {
      installing.value = false
    }
  })
}

async function doSyncDevices(row) {
  const key = row.instanceId + '-sync'
  try {
    await proxy.$modal.confirm(`从「${row.name}」拉取设备档案？启动插件时不会自动全量同步。`)
    setBusy(key, true)
    const res = await syncPluginDevices(row.instanceId)
    const info = res.data || {}
    if (info.success === false) {
      proxy.$modal.msgError(info.msg || '同步失败')
    } else {
      proxy.$modal.msgSuccess(info.msg && info.msg !== 'OK' ? info.msg : `已同步 ${info.syncCount || 0} 台设备`)
    }
  } catch (e) {
    /* cancel or error shown */
  } finally {
    setBusy(key, false)
  }
}

async function doStart(row) {
  try {
    await proxy.$modal.confirm(`确认启动「${row.name}」？`)
    setBusy(row.instanceId, true)
    await startPluginInstance(row.instanceId)
    proxy.$modal.msgSuccess('已启动')
    await loadList()
  } catch (e) {
    /* cancel or error shown */
  } finally {
    setBusy(row.instanceId, false)
  }
}
async function doStop(row) {
  try {
    await proxy.$modal.confirm(`确认停止「${row.name}」？`)
    setBusy(row.instanceId, true)
    await stopPluginInstance(row.instanceId)
    proxy.$modal.msgSuccess('已停止')
    await loadList()
  } catch (e) {
    /* */
  } finally {
    setBusy(row.instanceId, false)
  }
}
async function doRestart(row) {
  try {
    await proxy.$modal.confirm(`确认重启「${row.name}」？`)
    setBusy(row.instanceId, true)
    await restartPluginInstance(row.instanceId)
    proxy.$modal.msgSuccess('已重启')
    await loadList()
  } catch (e) {
    /* */
  } finally {
    setBusy(row.instanceId, false)
  }
}
async function doUninstall(row) {
  try {
    await proxy.$modal.confirm(`确认卸载「${row.name}」？将删除实例配置。`)
    await uninstallPluginInstance(row.instanceId)
    proxy.$modal.msgSuccess('已卸载')
    await loadList()
  } catch (e) {
    /* */
  }
}

function normalizeSchema(schema) {
  if (!Array.isArray(schema)) return []
  return schema
    .map((f) => {
      const code = f.code != null ? String(f.code) : f.key != null ? String(f.key) : ''
      let type = String(f.type || 'string').toLowerCase()
      if (type === 'switch') type = 'boolean'
      if (type === 'text') type = 'string'
      if (type === 'select') type = 'options'
      const fallback = f.default !== undefined ? f.default : f.defaultValue
      return {
        code,
        name: f.name || f.label || code,
        desc: f.desc || f.description || '',
        type,
        required: !!f.required,
        options: (f.options || []).map((opt) => ({
          value: opt.value,
          label: opt.label ?? String(opt.value ?? '')
        })),
        defaultValue: fallback
      }
    })
    .filter(Boolean)
}

/** schema 标了必填的字段在保存前校验；数值型 0 是合法值，只有空值才算未填 */
function fieldRules(field) {
  if (!field.required || field.type === 'boolean') return []
  return [
    {
      trigger: ['blur', 'change'],
      validator: (rule, value, callback) => {
        const empty = value === undefined || value === null || String(value).trim() === ''
        callback(empty ? new Error(`请填写${field.name}`) : undefined)
      }
    }
  ]
}
function cfgSnapshot() {
  const f = cfgForm.value || {}
  return JSON.stringify({ remark: f.remark, config: f.config })
}

async function openConfig(row) {
  let res
  try {
    res = await getPluginInstance(row.instanceId)
  } catch {
    return
  }
  const d = res.data || {}
  const config = { ...(d.config || {}) }
  const schema = normalizeSchema(d.configSchema)
  schema.forEach((f) => {
    if (config[f.code] === undefined || config[f.code] === null || config[f.code] === '') {
      if (f.defaultValue !== undefined) config[f.code] = f.defaultValue
    }
    if (f.type === 'options' && (config[f.code] === '' || config[f.code] === null)) {
      config[f.code] = undefined
    }
  })
  Object.keys(config).forEach((k) => {
    if (k.startsWith('_')) delete config[k]
  })
  schemaFields.value = schema
  cfgForm.value = {
    instanceId: d.instanceId,
    ip: d.ip || '',
    port: d.port,
    apis: d.apis || '',
    remark: d.remark || '',
    config
  }
  cfgTitle.value = `接入参数配置 · ${d.name}（实例 ${d.instanceId}）`
  cfgSavedSnapshot = cfgSnapshot()
  cfgOpen.value = true
}

async function doTest() {
  // 后端测试的是已保存的配置，表单有改动时先说明，避免误以为测的是正在填写的参数
  const dirty = cfgSnapshot() !== cfgSavedSnapshot
  testing.value = true
  try {
    const res = await testPluginConnection(cfgForm.value.instanceId)
    const d = res.data || {}
    const suffix = dirty ? '（表单中的修改尚未保存，本次测试的是已保存的配置）' : ''
    if (d.success) proxy.$modal.msgSuccess((d.message || '连接正常') + suffix)
    else proxy.$modal.msgWarning((d.message || '连接失败') + suffix)
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    testing.value = false
  }
}

async function saveConfig() {
  try {
    await cfgFormRef.value?.validate()
  } catch {
    proxy.$modal.msgWarning('还有必填项未填写')
    return
  }
  saving.value = true
  try {
    await updatePluginConfig(cfgForm.value.instanceId, {
      ip: cfgForm.value.ip,
      port: cfgForm.value.port,
      apis: cfgForm.value.apis,
      remark: cfgForm.value.remark,
      config: cfgForm.value.config
    })
    proxy.$modal.msgSuccess('已保存并生效')
    cfgOpen.value = false
    await loadList()
  } catch {
    /* 错误提示由请求拦截器统一弹出，保留弹窗内容便于修改后重试 */
  } finally {
    saving.value = false
  }
}

async function openDrawer(row, tab = 'stats') {
  currentId.value = row.instanceId
  drawerTitle.value = `${row.name} · 实例 ${row.instanceId}`
  openingLogs = true
  logKeyword.value = ''
  logType.value = undefined
  logLevel.value = undefined
  drawerTab.value = tab
  fillHealth(row)
  drawerOpen.value = true
  try {
    if (tab === 'logs') {
      await loadLogs(true)
    } else {
      await loadDrawerStats(row.instanceId)
    }
  } finally {
    openingLogs = false
  }
}

async function loadDrawerStats(id) {
  drawerStatsLoading.value = true
  try {
    const res = await getPluginInstanceStats(id)
    if (currentId.value !== id) return
    const d = res.data || {}
    drawerStats.value = {
      total: Number(d.total || 0),
      todayTotal: Number(d.todayTotal || 0),
      todayFailed: Number(d.todayFailed || 0)
    }
    const rows = d.typeDist || []
    const max = Math.max(1, ...rows.map((r) => Number(r.total || 0)))
    typeDist.value = rows
      .slice()
      .sort((a, b) => Number(b.total) - Number(a.total))
      .map((r) => ({ ...r, percent: Math.round((Number(r.total) / max) * 100) }))
    hourlyTrend.value = d.hourlyTrend || []
    if (d.runtime) {
      fillHealth({
        ...drawerHealth.value,
        ...d.runtime,
        restartCount: d.restartCount ?? d.runtime.restartCount
      })
    }
    nextTick(() => renderTrend())
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    drawerStatsLoading.value = false
  }
}

function disposeTrendChart() {
  if (trendChart) {
    trendChart.dispose()
    trendChart = null
  }
}

function renderTrend() {
  if (!trendChartRef.value) return
  // destroy-on-close 会重建 DOM，旧实例挂在已销毁节点上，需重新 init
  if (trendChart && trendChart.getDom() !== trendChartRef.value) {
    disposeTrendChart()
  }
  if (!trendChart) trendChart = echarts.init(trendChartRef.value)
  const points = hourlyTrend.value || []
  if (!points.length) {
    trendChart.clear()
    return
  }
  trendChart.setOption(
    {
      grid: { left: 36, right: 12, top: 16, bottom: 28 },
      xAxis: {
        type: 'category',
        data: points.map((p) => String(p.timePoint || '').slice(11, 16)),
        axisLabel: { color: '#94a3b8', fontSize: 11 },
        axisLine: { lineStyle: { color: '#e2e8f0' } }
      },
      yAxis: {
        type: 'value',
        splitLine: { lineStyle: { color: '#f1f5f9' } },
        axisLabel: { color: '#94a3b8', fontSize: 11 }
      },
      tooltip: { trigger: 'axis' },
      series: [
        {
          type: 'bar',
          data: points.map((p) => Number(p.total || 0)),
          itemStyle: { color: '#2563eb', borderRadius: [3, 3, 0, 0] },
          barMaxWidth: 16
        }
      ]
    },
    true
  )
  nextTick(() => trendChart?.resize())
}

/** 将后台日志行映射为原型控制台条目（忽略原有分类型卡片逻辑） */
function mapToConsoleLine(row) {
  const title = String(row.title || '').trim()
  const content = String(row.content || '').trim()
  const joined = [title, content].filter(Boolean).join(' · ')
  const text = joined || '—'
  let level = 'INFO'
  const lower = text.toLowerCase()
  if (String(row.type) === '4' || /失败|error|exception|超时/.test(lower)) level = 'ERROR'
  else if (/warn|警告|降级|缓慢/.test(lower)) level = 'WARN'
  else if (String(row.type) === '5' || /debug|心跳|trace/.test(lower)) level = 'DEBUG'
  return {
    id: row.id,
    time: row.createTime || '',
    level,
    type: row.type,
    message: text
  }
}

async function loadLogs(reset = true) {
  if (!currentId.value) return
  if (!reset && (logFinished.value || logLoading.value || logLoadingMore.value)) return
  const seq = ++logRequestSeq
  const page = reset ? 1 : logPage.value + 1
  const instanceId = currentId.value
  if (reset) logLoading.value = true
  else logLoadingMore.value = true
  try {
    const res = await getPluginInstanceLogs(instanceId, {
      pageNum: page,
      pageSize: LOG_PAGE_SIZE,
      type: logType.value || undefined,
      keyword: logKeyword.value ? logKeyword.value.trim() : undefined
    })
    if (seq !== logRequestSeq || currentId.value !== instanceId) return
    const rows = (res.rows || []).map(mapToConsoleLine)
    consoleLogs.value = reset ? rows : consoleLogs.value.concat(rows)
    logPage.value = page
    const total = Number(res.total || 0)
    logFinished.value = rows.length < LOG_PAGE_SIZE || consoleLogs.value.length >= total
  } finally {
    if (seq === logRequestSeq) {
      logLoading.value = false
      logLoadingMore.value = false
    }
  }
}

function onLogScroll(event) {
  const el = event.currentTarget
  if (!el || logFinished.value || logLoading.value || logLoadingMore.value) return
  if (el.scrollHeight - el.scrollTop - el.clientHeight <= 48) {
    loadLogs(false)
  }
}

function padLevel(level) {
  const s = String(level || 'INFO')
  return (s + '     ').slice(0, 5)
}
function formatLogTime(t) {
  if (!t) return '--:--:--.---'
  const s = String(t)
  // 优先展示 HH:mm:ss.SSS / HH:mm:ss
  const m = s.match(/(\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?)/)
  return m ? m[1] : s
}
function downloadLogs() {
  const lines = displayLogs.value.map((l) => `${l.time} [${formatLogType(l.type)}] ${l.message}`)
  if (!lines.length) {
    proxy.$modal.msgWarning('暂无可下载日志')
    return
  }
  const blob = new Blob([lines.join('\n') + '\n'], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `plugin-${currentId.value}-runtime.log`
  a.click()
  URL.revokeObjectURL(url)
}

watch(drawerOpen, (open) => {
  if (!open) {
    disposeTrendChart()
    fillHealth(emptyHealth())
  }
})
watch(drawerTab, (t) => {
  if (t === 'stats') nextTick(() => renderTrend())
  if (t === 'logs' && !openingLogs) loadLogs(true)
})
watch([logType, logKeyword], () => {
  if (!drawerOpen.value || drawerTab.value !== 'logs' || openingLogs) return
  window.clearTimeout(logFilterTimer)
  logFilterTimer = window.setTimeout(() => loadLogs(true), 300)
})
onBeforeUnmount(() => {
  disposeTrendChart()
})

loadList()
</script>

<style scoped>
.plugin-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.plugin-summary-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sum-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  background: #fff;
  color: #64748b;
  font-size: 13px;
  line-height: 1.5;
  cursor: pointer;
  transition:
    border-color 0.15s,
    background-color 0.15s,
    color 0.15s;
}
.sum-chip b {
  color: #0f172a;
  font-weight: 700;
}
.sum-chip.ok b {
  color: #16a34a;
}
.sum-chip.err b {
  color: #dc2626;
}
.sum-chip:hover {
  border-color: #94a3b8;
}
.sum-chip:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 1px;
}
.sum-chip.active {
  border-color: #2563eb;
  background: #eff6ff;
  color: #1d4ed8;
}
.plugin-summary-actions {
  display: flex;
  gap: 8px;
}

.pc-main {
  flex: 1;
  min-width: 0;
}
.pc-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.pc-name {
  font-size: 15px;
  color: #0f172a;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.pc-meta {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  line-height: 1.5;
}
.pc-health {
  margin-top: 7px;
  font-size: 12px;
  line-height: 1.5;
}
.pc-health.err {
  color: #dc2626;
}
.cfg-hint {
  margin: 0 0 14px;
  color: #64748b;
  font-size: 13px;
  line-height: 1.5;
}

.schema-builder {
  width: 100%;
}
.schema-list {
  margin-bottom: 10px;
}
.schema-item {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #fff;
}
.schema-item-head,
.schema-options-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}
.schema-item-head b,
.schema-options-head b {
  color: #0f172a;
  font-size: 13px;
  font-weight: 600;
}
.schema-fields {
  display: grid;
  grid-template-columns: minmax(180px, 1fr) minmax(0, 1.15fr) minmax(0, 1.15fr) 112px;
  column-gap: 28px;
  row-gap: 12px;
}
.schema-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.schema-field > span {
  color: #64748b;
  font-size: 12px;
  line-height: 1.4;
}
.schema-field :deep(.el-select),
.schema-field :deep(.el-input) {
  width: 100%;
  min-width: 0;
}
.schema-field.span-2 {
  grid-column: span 2;
}
.schema-required {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
}
.schema-required em {
  color: #334155;
  font-style: normal;
  font-size: 13px;
}
.schema-options {
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafc;
}
.schema-option {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto;
  gap: 12px;
  align-items: end;
  margin-bottom: 8px;
}
.schema-error {
  margin-top: 8px;
  color: #dc2626;
  font-size: 12px;
}
.schema-preview {
  max-height: 180px;
  overflow: auto;
  margin: 10px 0 0;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  color: #334155;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
}
.install-grid,
.cfg-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 4px 20px;
}
.install-grid :deep(.el-form-item),
.cfg-grid :deep(.el-form-item) {
  margin-bottom: 14px;
  min-width: 0;
}
.install-grid :deep(.el-form-item__content),
.cfg-grid :deep(.el-form-item__content) {
  min-width: 0;
}
.install-grid :deep(.el-input),
.cfg-grid :deep(.el-input),
.cfg-grid :deep(.el-select),
.cfg-grid :deep(.el-select-v2),
.cfg-grid :deep(.el-input-number),
.cfg-grid :deep(.el-textarea) {
  width: 100%;
}
.install-grid :deep(.el-form-item.full),
.install-grid .full,
.cfg-grid :deep(.el-form-item.full),
.cfg-grid .full {
  grid-column: 1 / -1;
}
:deep(.el-drawer__header) {
  margin-bottom: 8px;
  padding-bottom: 0;
}
:deep(.el-drawer__body) {
  padding-top: 8px;
}
.drawer-health {
  margin: 0 0 14px;
  padding: 12px 14px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
}
.drawer-health.is-running {
  background: #f0fdf4;
  border-color: #bbf7d0;
}
.drawer-health.is-abnormal {
  background: #fef2f2;
  border-color: #fecaca;
}
.drawer-health.is-stopped,
.drawer-health.is-installed {
  background: #f8fafc;
}
.drawer-health-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.drawer-health-head b {
  font-size: 14px;
  color: #0f172a;
}
.drawer-health-reason {
  margin: 8px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: #334155;
  word-break: break-all;
}
.drawer-health.is-abnormal .drawer-health-reason {
  color: #dc2626;
}
.drawer-health-meta {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  color: #64748b;
  font-size: 12px;
  line-height: 1.5;
}
.drawer-health-meta .err {
  color: #dc2626;
}
.stat-row {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
}
.mini-stat {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px 16px;
}
.mini-stat .label {
  color: #64748b;
  font-size: 13px;
  margin-bottom: 8px;
}
.mini-stat .value {
  font-size: 24px;
  font-weight: 700;
  color: #0f172a;
}
.mt16 {
  margin-top: 16px;
}
.trend-chart {
  width: 100%;
  height: 180px;
}
.trend-empty {
  height: 48px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.plugin-pager {
  margin-top: 16px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.06);
  display: flex;
  justify-content: flex-end;
}
.plugin-pager :deep(.pagination-container) {
  margin: 0 !important;
  padding: 10px 16px !important;
  border: none;
  background: transparent;
}
.log-filter {
  width: 100%;
}
.log-line {
  word-break: break-all;
}
.log-line .t {
  color: #64748b;
  margin-right: 6px;
}
.log-line .lv-3 {
  color: #38bdf8;
}
.log-line .lv-1 {
  color: #16a34a;
}
.log-line .lv-2 {
  color: #facc15;
}
.log-line .lv-4 {
  color: #f87171;
}
.empty-log {
  color: #64748b;
}
.log-more {
  margin-top: 8px;
  color: #64748b;
  text-align: center;
}
@media (max-width: 900px) {
  .install-grid,
  .cfg-grid,
  .stat-row,
  .schema-fields,
  .schema-option {
    grid-template-columns: 1fr;
  }
  .schema-field.span-2 {
    grid-column: auto;
  }
}
</style>

<style>
/* 抽屉 teleport 到 body 后，scoped 选择器可能打不到标题间距 */
.plugin-drawer .el-drawer__header {
  margin-bottom: 8px;
  padding-bottom: 0;
}
.plugin-drawer .el-drawer__body {
  padding-top: 8px;
}
.plugin-config-dialog.el-dialog {
  display: flex;
  flex-direction: column;
  max-height: 95vh;
  overflow: hidden;
}
.plugin-config-dialog .el-dialog__body {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.plugin-config-dialog .install-scroll {
  max-height: calc(78vh - 124px);
  overflow: auto;
  scrollbar-width: none;
}
</style>
