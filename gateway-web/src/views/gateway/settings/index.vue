<template>
  <div class="gw-page">
    <div class="gw-card">
      <el-tabs v-model="activeTab" class="settings-tabs">
        <!-- ==================== 系统核心参数 ==================== -->
        <el-tab-pane label="系统参数" name="core">
          <div class="tab-body" v-loading="coreLoading">
            <div class="gw-card core-card">
              <el-tabs v-model="coreSection" class="core-tabs">
                <el-tab-pane label="网关标识" name="identity">
                  <div class="set-list">
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">网关名称</div>
                      </div>
                      <el-input v-model="coreForm['gateway.name']" placeholder="如：园区一号网关" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">网关编码</div>
                        <div class="set-hint">同步上级平台时作为本网关标识</div>
                      </div>
                      <el-input v-model="coreForm['gateway.code']" placeholder="如：GW-0001" />
                    </div>
                  </div>
                </el-tab-pane>
                <el-tab-pane label="数据与存储" name="storage">
                  <div class="set-list">
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">消息保留天数</div>
                        <div class="set-hint">每天凌晨 1 点清理超期消息数据。删除前先打包备份，备份失败则本次不删除</div>
                      </div>
                      <el-input-number v-model="coreNumbers.preservedDays" controls-position="right" :max="3650" :min="1" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">设备离线判定（秒）</div>
                        <div class="set-hint">超过该时长没有心跳或上报，判定为离线</div>
                      </div>
                      <el-input-number v-model="coreNumbers.offlineThreshold" controls-position="right" :max="86400" :min="10" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">临时文件目录</div>
                        <div class="set-hint">截图等文件的存放路径，留空则使用上传目录/temp</div>
                      </div>
                      <el-input v-model="coreForm['gateway.temp.dir']" placeholder="留空则使用上传目录/temp" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">临时文件保留（小时）</div>
                        <div class="set-hint">超时文件由定时任务自动删除</div>
                      </div>
                      <el-input-number v-model="coreNumbers.tempRetainHours" controls-position="right" :max="8760" :min="1" />
                    </div>
                  </div>
                </el-tab-pane>
                <el-tab-pane label="插件健康与重启" name="plugin">
                  <div class="set-list">
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">异常自动重启</div>
                        <div class="set-hint">按下方阈值巡检真实连接，并自动恢复异常插件</div>
                      </div>
                      <el-switch v-model="coreSwitches.autorestart" />
                    </div>
                    <div class="set-row">
                      <div class="set-text"><div class="set-name">巡检间隔（秒）</div></div>
                      <el-input-number v-model="coreNumbers.healthInterval" controls-position="right" :max="3600" :min="2" />
                    </div>
                    <div class="set-row">
                      <div class="set-text"><div class="set-name">检查超时（秒）</div></div>
                      <el-input-number v-model="coreNumbers.healthTimeout" controls-position="right" :max="60" :min="1" />
                    </div>
                    <div class="set-row">
                      <div class="set-text"><div class="set-name">连续失败阈值</div></div>
                      <el-input-number v-model="coreNumbers.failureThreshold" controls-position="right" :max="20" :min="1" />
                    </div>
                    <div class="set-row">
                      <div class="set-text"><div class="set-name">连续恢复阈值</div></div>
                      <el-input-number v-model="coreNumbers.recoveryThreshold" controls-position="right" :max="20" :min="1" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">最大自动重启次数</div>
                        <div class="set-hint">按 10 / 20 / 40 秒退避，0 表示不重启</div>
                      </div>
                      <el-input-number v-model="coreNumbers.maxRestarts" controls-position="right" :max="20" :min="0" />
                    </div>
                  </div>
                </el-tab-pane>
                <el-tab-pane label="同步策略" name="sync">
                  <div class="set-list">
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">推送失败自动重试</div>
                        <div class="set-hint">从 30 秒起逐次加倍补推，只补推失败的平台</div>
                      </div>
                      <el-switch v-model="coreSwitches.syncRetry" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">最大自动重试次数</div>
                        <div class="set-hint">超过后保持“同步失败”，可在消息管理中手工重推</div>
                      </div>
                      <el-input-number v-model="coreNumbers.syncRetryMax" controls-position="right" :max="20" :min="0" />
                    </div>
                    <div class="set-row">
                      <div class="set-text">
                        <div class="set-name">新设备自动同步上级</div>
                        <div class="set-hint">关闭后需要在设备管理中手工指定同步</div>
                      </div>
                      <el-switch v-model="coreSwitches.autosync" />
                    </div>
                  </div>
                </el-tab-pane>
              </el-tabs>
            </div>
            <div class="tab-foot">
              <el-button :loading="coreSaving" type="primary" v-hasPermi="['system:config:edit']" @click="saveCore">保存核心参数</el-button>
            </div>
          </div>
        </el-tab-pane>
        <!-- ==================== 网络 / IP 配置 ==================== -->
        <el-tab-pane label="时间 / 网络" name="network">
          <div class="tab-body">
            <div class="gw-card time-card" v-loading="timeLoading">
              <div class="time-main">
                <div class="time-readout">
                  <div class="time-kicker">
                    网关当前时间
                    <span class="gw-badge" :class="timeBadgeClass">{{ timeBadgeText }}</span>
                  </div>
                  <div class="time-value">{{ timeText }}</div>
                  <div class="time-meta">
                    时区 {{ timeInfo?.timezone || '-' }}（UTC{{ timeInfo?.utcOffset || '' }}）
                    <template v-if="timeSkewText"> · {{ timeSkewText }}</template>
                  </div>
                </div>
                <div class="time-ntp">
                  <div class="ntp-switch">
                    <span>NTP 自动校时</span>
                    <el-switch v-model="ntpForm.enabled" />
                  </div>
                  <el-input v-model="ntpForm.server" placeholder="如 ntp.aliyun.com，多个用空格分隔" />
                  <el-button :loading="ntpSaving" type="primary" v-hasPermi="['system:config:edit']" @click="saveNtp">保存校时设置</el-button>
                </div>
              </div>
              <div class="time-manual">
                <el-date-picker
                  v-model="timeTarget"
                  :clearable="false"
                  :disabled="ntpForm.enabled"
                  format="YYYY-MM-DD HH:mm:ss"
                  placeholder="选择日期时间"
                  type="datetime"
                  value-format="YYYY-MM-DD HH:mm:ss"
                />
                <el-button :disabled="ntpForm.enabled" @click="useBrowserTime">填入本机时间</el-button>
                <el-button
                  :disabled="ntpForm.enabled"
                  :loading="timeSaving"
                  type="primary"
                  v-hasPermi="['system:config:edit']"
                  @click="saveSystemTime"
                >
                  设置系统时间
                </el-button>
                <span class="time-manual-note">{{
                  ntpForm.enabled ? 'NTP 开启时按服务器自动校时，手动设置暂不可用' : '手动修改系统时间并写入硬件时钟，改动超过一分钟会先确认'
                }}</span>
              </div>
            </div>

            <div class="gw-card nic-card" v-loading="netLoading">
              <el-empty description="未识别到可配置网卡" v-if="!netLoading && nics.length === 0" />
              <el-tabs v-model="activeNic" class="nic-tabs" v-else>
                <el-tab-pane v-for="nic in nics" :name="nic.name" :key="nic.name">
                  <template #label>
                    <span class="nic-tab">
                      {{ nic.name }}
                      <i class="nic-dot" :class="{ on: nic.up }" />
                    </span>
                  </template>
                  <div class="nic-pane" v-if="netForm[nic.name]">
                    <div class="nic-head">
                      <div>
                        <div class="nic-name">{{ nic.displayName && nic.displayName !== nic.name ? nic.displayName : '网卡 ' + nic.name }}</div>
                        <div class="nic-sub">MAC {{ nic.mac || '—' }} · 当前地址 {{ currentAddr(nic) || '—' }}</div>
                      </div>
                      <span class="gw-badge" :class="nic.up ? 'ok' : 'off'">{{ nic.up ? '已连接' : '未连接' }}</span>
                    </div>
                    <div class="nic-mode">
                      <span>获取方式</span>
                      <el-radio-group v-model="netForm[nic.name].mode">
                        <el-radio label="dhcp">DHCP 自动获取</el-radio>
                        <el-radio label="static">静态 IP</el-radio>
                      </el-radio-group>
                    </div>
                    <div class="nic-fields">
                      <label>
                        IP 地址
                        <el-input v-model="netForm[nic.name].ip" :disabled="netForm[nic.name].mode === 'dhcp'" placeholder="如 192.168.1.100" />
                      </label>
                      <label>
                        子网掩码
                        <el-input v-model="netForm[nic.name].netmask" :disabled="netForm[nic.name].mode === 'dhcp'" placeholder="如 255.255.255.0" />
                      </label>
                      <label>
                        默认网关
                        <el-input v-model="netForm[nic.name].gateway" :disabled="netForm[nic.name].mode === 'dhcp'" placeholder="可留空" />
                      </label>
                      <label>
                        DNS
                        <el-input v-model="netForm[nic.name].dns" :disabled="netForm[nic.name].mode === 'dhcp'" placeholder="多个用英文逗号分隔" />
                      </label>
                    </div>
                  </div>
                </el-tab-pane>
              </el-tabs>

              <div class="tab-foot nic-foot" v-if="nics.length > 0">
                <el-button icon="Refresh" @click="loadNetwork">重新读取网卡</el-button>
                <el-button :loading="netSaving" type="primary" v-hasPermi="['system:config:edit']" @click="saveNetwork">保存网络配置</el-button>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- ==================== 上级平台配置 ==================== -->
        <el-tab-pane label="消息同步" name="upstream">
          <div class="tab-body" v-loading="upstreamLoading">
            <!-- 上级平台列表（多平台） -->
            <div class="gw-card mb14">
              <div class="gw-card-head">
                <h2>上级平台（消息推送）</h2>
                <el-button icon="Plus" size="small" type="primary" v-hasPermi="['sys:upstream:add']" @click="openUpstreamDialog()">
                  新增上级平台
                </el-button>
              </div>
              <div class="gw-card-body no-pad">
                <el-table :data="upstreamList" max-height="420" size="default">
                  <el-table-column label="平台名称" min-width="130" prop="name" />
                  <el-table-column align="center" label="平台代码" prop="code" width="130">
                    <template #default="scope">
                      <span class="gw-mono">{{ scope.row.code }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="推送方式" width="110">
                    <template #default="scope">
                      <el-tag effect="plain" size="small" :type="PUSH_TYPE_META[scope.row.pushType]?.tag || 'info'">
                        {{ PUSH_TYPE_META[scope.row.pushType]?.label || scope.row.pushType }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="目标地址" min-width="220">
                    <template #default="scope">
                      <span class="gw-mono gw-small">{{ upstreamTarget(scope.row) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="通道状态" width="100">
                    <template #default="scope">
                      <span class="gw-badge off" v-if="scope.row.status !== '1'">已停用</span>
                      <span
                        class="gw-badge"
                        :class="upstreamAliveMap[scope.row.code] ? 'ok' : 'err'"
                        :title="upstreamStatusTip(scope.row.code)"
                        v-else
                      >
                        {{ upstreamStatusText(scope.row.code) }}
                      </span>
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="启用" width="80">
                    <template #default="scope">
                      <el-switch
                        v-model="scope.row.status"
                        active-value="1"
                        inactive-value="0"
                        v-hasPermi="['sys:upstream:edit']"
                        @change="toggleUpstream(scope.row)"
                      />
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="操作" width="120">
                    <template #default="scope">
                      <el-button link type="primary" v-hasPermi="['sys:upstream:edit']" @click="openUpstreamDialog(scope.row)">编辑</el-button>
                      <el-button link type="danger" v-hasPermi="['sys:upstream:remove']" @click="deleteUpstream(scope.row)">删除</el-button>
                    </template>
                  </el-table-column>
                  <template #empty>
                    <el-empty description="暂无上级平台，新增后接入消息将统一格式化并同步推送" :image-size="70" />
                  </template>
                </el-table>
              </div>
              <div class="gw-card-body" style="border-top: 1px solid #f1f5f9">
                <span class="gw-muted gw-small">
                  支持同时对接多个上级平台；推送方式支持 HTTP/HTTPS 直推、Redis 队列、RabbitMQ 消息队列。 所有消息使用同一种格式（含全局唯一
                  id，上级按其去重保证幂等）；推送失败会自动重试，也可在消息管理中手工重推；配置保存后热生效。
                </span>
                <div class="gw-muted gw-small" v-if="deliveryStatus">
                  当前排队待推送 {{ deliveryStatus.queued }} 条，等待自动重试 {{ deliveryStatus.retryPending }} 条{{
                    deliveryStatus.retryEnabled ? `（最多重试 ${deliveryStatus.retryMax} 次）` : '（自动重试已关闭）'
                  }}
                </div>
              </div>
            </div>

            <!-- 级联上级平台 -->
            <div class="gw-card">
              <div class="gw-card-head">
                <h2>级联上级平台（WebSocket 级联）</h2>
                <el-button icon="Plus" size="small" type="primary" v-hasPermi="['sys:cascade:add']" @click="openCascadeDialog()">新增平台</el-button>
              </div>
              <div class="gw-card-body no-pad">
                <el-table :data="cascadeList" max-height="420" size="default">
                  <el-table-column label="平台名称" min-width="140" prop="name" />
                  <el-table-column align="center" label="平台代码" prop="code" width="140">
                    <template #default="scope">
                      <span class="gw-mono">{{ scope.row.code }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="平台地址" min-width="180" prop="ip">
                    <template #default="scope">
                      <span class="gw-mono">{{ scope.row.ip }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="连接状态" width="110">
                    <template #default="scope">
                      <span class="gw-badge" :class="scope.row.online === '1' ? 'ok' : 'off'">
                        {{ scope.row.online === '1' ? '已连接' : '未连接' }}
                      </span>
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="启用" width="90">
                    <template #default="scope">
                      <el-switch
                        v-model="scope.row.status"
                        active-value="1"
                        inactive-value="0"
                        v-hasPermi="['sys:cascade:edit']"
                        @change="toggleCascade(scope.row)"
                      />
                    </template>
                  </el-table-column>
                  <el-table-column align="center" label="操作" width="140">
                    <template #default="scope">
                      <el-button link type="primary" v-hasPermi="['sys:cascade:edit']" @click="openCascadeDialog(scope.row)">编辑</el-button>
                      <el-button link type="danger" v-hasPermi="['sys:cascade:remove']" @click="deleteCascade(scope.row)">删除</el-button>
                    </template>
                  </el-table-column>
                  <template #empty>
                    <el-empty description="暂无级联上级平台" :image-size="70" />
                  </template>
                </el-table>
              </div>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 上级平台编辑对话框 -->
    <el-dialog v-model="upstreamOpen" append-to-body :title="upstreamForm.id ? '编辑上级平台' : '新增上级平台'" width="720px">
      <el-form class="dialog-form" label-width="110px" :model="upstreamForm" ref="upstreamFormRef">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="平台名称" prop="name" :rules="[{ required: true, message: '请输入平台名称' }]">
              <el-input v-model="upstreamForm.name" placeholder="如：市级物联平台" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="平台代码" prop="code" :rules="[{ required: true, message: '请输入平台代码' }]">
              <el-input v-model="upstreamForm.code" :disabled="!!upstreamForm.id" placeholder="唯一代码，如 city-pf" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="推送方式" prop="pushType">
          <el-select v-model="upstreamForm.pushType" style="width: 100%">
            <el-option label="HTTP / HTTPS 直接推送" value="url" />
            <el-option label="Redis 队列推送" value="redis" />
            <el-option label="RabbitMQ 消息队列" value="mq" />
          </el-select>
          <div class="gw-muted gw-small">切换后下方参数动态变化；保存后推送通道热重载生效</div>
        </el-form-item>

        <template v-if="upstreamForm.pushType === 'url'">
          <el-form-item label="推送地址列表" required>
            <el-input
              v-model="upstreamCfg.pushUrls"
              placeholder="每行一个 URL，或英文逗号分隔；网关将统一消息 JSON 以 POST 推送"
              :rows="4"
              type="textarea"
            />
          </el-form-item>
          <el-form-item label="请求超时（秒）">
            <el-input-number v-model="upstreamCfg.timeout" controls-position="right" :max="120" :min="1" />
            <div class="gw-muted gw-small">上级平台需返回 2xx 才算推送成功；超时或其它状态码按失败处理并自动重试</div>
          </el-form-item>
        </template>

        <template v-if="upstreamForm.pushType === 'mq'">
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="MQ 地址" required>
                <el-input v-model="upstreamCfg.ip" placeholder="RabbitMQ 主机地址" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="端口">
                <el-input-number v-model="upstreamCfg.port" controls-position="right" :max="65535" :min="1" style="width: 100%" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="用户名">
                <el-input v-model="upstreamCfg.username" placeholder="用户名" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="密码">
                <el-input v-model="upstreamCfg.password" placeholder="密码" show-password type="password" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="vhost">
                <el-input v-model="upstreamCfg.vhost" placeholder="默认 /" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="队列名">
                <el-input v-model="upstreamCfg.queue" placeholder="默认 za_monitor" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="交换机">
                <el-input v-model="upstreamCfg.exchange" placeholder="默认 za" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="路由键">
                <el-input v-model="upstreamCfg.key" placeholder="默认 za" />
              </el-form-item>
            </el-col>
          </el-row>
        </template>

        <template v-if="upstreamForm.pushType === 'redis'">
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="Redis 地址">
                <el-input v-model="upstreamCfg.ip" placeholder="默认 127.0.0.1" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="端口">
                <el-input-number v-model="upstreamCfg.port" controls-position="right" :max="65535" :min="1" style="width: 100%" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="密码">
                <el-input v-model="upstreamCfg.password" placeholder="密码" show-password type="password" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="库编号（db）">
                <el-input v-model="upstreamCfg.db" placeholder="默认 6" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="队列名">
            <el-input v-model="upstreamCfg.redisQueue" placeholder="默认 GATEWAY_QUEUE" />
            <div class="gw-muted gw-small">消息以 LPUSH 写入该列表；未设置密码的 Redis 密码留空即可</div>
          </el-form-item>
        </template>

        <el-form-item label="启用">
          <el-switch v-model="upstreamForm.status" active-value="1" inactive-value="0" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="upstreamForm.remark" :rows="2" type="textarea" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :loading="upstreamTesting" @click="testUpstreamForm">测试连接</el-button>
        <el-button @click="upstreamOpen = false">取 消</el-button>
        <el-button :loading="upstreamSaving" type="primary" @click="saveUpstream">保存并生效</el-button>
      </template>
    </el-dialog>

    <!-- 级联平台编辑对话框 -->
    <el-dialog v-model="cascadeOpen" append-to-body :title="cascadeForm.id ? '编辑级联平台' : '新增级联平台'" width="480px">
      <el-form label-width="90px" :model="cascadeForm" ref="cascadeFormRef">
        <el-form-item label="平台名称" prop="name" :rules="[{ required: true, message: '请输入平台名称' }]">
          <el-input v-model="cascadeForm.name" placeholder="如：市级物联平台" />
        </el-form-item>
        <el-form-item label="平台代码" prop="code" :rules="[{ required: true, message: '请输入平台代码' }]">
          <el-input v-model="cascadeForm.code" placeholder="唯一代码，如 city-pf" />
        </el-form-item>
        <el-form-item label="平台地址" prop="ip" :rules="[{ required: true, message: '请输入平台地址' }]">
          <el-input v-model="cascadeForm.ip" placeholder="上级平台级联接入地址" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="cascadeForm.status" active-value="1" inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cascadeOpen = false">取 消</el-button>
        <el-button :loading="cascadeSaving" type="primary" @click="saveCascade">保 存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup name="GatewaySettings">
import { onMounted, onUnmounted } from 'vue'
import {
  getCoreParams,
  saveCoreParams,
  getSystemTime,
  setSystemTime,
  setNtp,
  listNetworkInterfaces,
  getNetworkConfig,
  saveNetworkConfig
} from '@/api/sys/setting'
import { selectUpstream, addUpstream, updateUpstream, delUpstream, testUpstream, getUpstreamStatus, getDeliveryStatus } from '@/api/sys/upstream'
import { listCascade, addCascade, updateCascade, delCascade } from '@/api/sys/cascade'

const { proxy } = getCurrentInstance()

const activeTab = ref('core')

// ==================== 网络 / IP ====================
const netLoading = ref(false)
const netSaving = ref(false)
const nics = ref([])
const activeNic = ref('')
const netForm = reactive({})

function currentAddr(nic) {
  const a = (nic.addresses || [])[0]
  return a ? `${a.ip}/${a.prefixLength}` : ''
}

async function loadNetwork() {
  netLoading.value = true
  try {
    const [nicRes, cfgRes] = await Promise.all([listNetworkInterfaces(), getNetworkConfig().catch(() => ({ data: '{}' }))])
    nics.value = nicRes.data || []
    let saved = {}
    try {
      saved = JSON.parse(cfgRes.data || '{}')
    } catch {}
    nics.value.forEach((nic) => {
      const s = saved[nic.name] || {}
      const cur = (nic.addresses || [])[0] || {}
      netForm[nic.name] = {
        mode: s.mode || 'static',
        ip: s.ip ?? cur.ip ?? '',
        netmask: s.netmask ?? cur.netmask ?? '',
        gateway: s.gateway ?? '',
        dns: s.dns ?? ''
      }
    })
    if (!nics.value.some((nic) => nic.name === activeNic.value)) {
      activeNic.value = nics.value[0] ? nics.value[0].name : ''
    }
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    netLoading.value = false
  }
}

const IPV4_RE = /^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$/
/** 子网掩码必须是连续的 1 后跟连续的 0（如 255.255.255.0） */
function isNetmask(value) {
  if (!IPV4_RE.test(value)) return false
  const bits = value
    .split('.')
    .map((n) => Number(n).toString(2).padStart(8, '0'))
    .join('')
  return /^1+0*$/.test(bits)
}
/** 静态 IP 的格式校验；返回第一条错误文案，全部正确返回空串 */
function validateNetwork() {
  for (const nic of nics.value) {
    const f = netForm[nic.name]
    if (!f || f.mode !== 'static') continue
    const ip = (f.ip || '').trim()
    const netmask = (f.netmask || '').trim()
    const gateway = (f.gateway || '').trim()
    const dnsList = (f.dns || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
    if (!IPV4_RE.test(ip)) return `网卡 ${nic.name}：IP 地址格式不正确`
    if (!isNetmask(netmask)) return `网卡 ${nic.name}：子网掩码格式不正确`
    if (gateway && !IPV4_RE.test(gateway)) return `网卡 ${nic.name}：默认网关格式不正确`
    const badDns = dnsList.find((d) => !IPV4_RE.test(d))
    if (badDns) return `网卡 ${nic.name}：DNS「${badDns}」格式不正确`
    Object.assign(f, { ip, netmask, gateway, dns: dnsList.join(',') })
  }
  return ''
}

async function saveNetwork() {
  const invalid = validateNetwork()
  if (invalid) {
    proxy.$modal.msgWarning(invalid)
    return
  }
  try {
    await proxy.$modal.confirm('确认保存网络配置？错误的 IP 配置可能导致网关管理页面无法访问。')
  } catch (e) {
    return
  }
  netSaving.value = true
  try {
    const payload = {}
    nics.value.forEach((nic) => {
      payload[nic.name] = netForm[nic.name]
    })
    await saveNetworkConfig(JSON.stringify(payload))
    proxy.$modal.msgSuccess('网络配置已保存')
  } catch (e) {
    // 失败原因已由请求拦截器弹出，这里不再重复提示
  } finally {
    netSaving.value = false
  }
}

// ==================== 核心参数 ====================
const coreLoading = ref(false)
const coreSaving = ref(false)
const coreForm = reactive({})
const coreNumbers = reactive({
  preservedDays: 30,
  offlineThreshold: 300,
  tempRetainHours: 24,
  healthInterval: 10,
  healthTimeout: 3,
  failureThreshold: 3,
  recoveryThreshold: 2,
  maxRestarts: 3,
  syncRetryMax: 5
})
const coreSwitches = reactive({ autorestart: true, autosync: false, syncRetry: true })
const coreSection = ref('identity')

// ==================== 系统时间 ====================
const timeLoading = ref(false)
const timeSaving = ref(false)
const ntpSaving = ref(false)
const timeInfo = ref(null)
const ntpForm = reactive({ enabled: false, server: 'ntp.aliyun.com' })
/** 网关时间与浏览器本地时间的毫秒差，用于时钟走秒 */
const timeOffset = ref(0)
const timeNow = ref(Date.now())
const timeTarget = ref('')
let timeTimer = null

const timeText = computed(() => formatDateTime(new Date(timeNow.value + timeOffset.value)))
const timeBadgeText = computed(() => {
  if (timeInfo.value?.supported === false) return '当前系统不支持校时'
  if (!ntpForm.enabled) return '手动校时'
  if (timeInfo.value?.ntpSynchronized === true) return 'NTP 已同步'
  if (timeInfo.value?.ntpSynchronized === false) return 'NTP 未同步'
  return 'NTP 自动校时'
})
const timeBadgeClass = computed(() => {
  if (timeInfo.value?.supported === false || timeInfo.value?.ntpSynchronized === false) return 'warn'
  return 'ok'
})
const timeSkewText = computed(() => {
  const skew = timeOffset.value
  const abs = Math.abs(skew)
  if (abs < 3000) return '与本机时间一致'
  const text = abs < 60000 ? `${Math.round(abs / 1000)} 秒` : `${Math.round(abs / 60000)} 分钟`
  return `比本机时间${skew > 0 ? '快' : '慢'}约 ${text}`
})

function pad2(n) {
  return String(n).padStart(2, '0')
}
function formatDateTime(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`
}

async function loadSystemTime() {
  timeLoading.value = true
  try {
    const res = await getSystemTime()
    timeInfo.value = res.data || null
    const serverNow = Number(res.data?.timestamp)
    timeOffset.value = Number.isFinite(serverNow) ? serverNow - Date.now() : 0
    timeNow.value = Date.now()
    timeTarget.value = formatDateTime(new Date(timeNow.value + timeOffset.value))
    ntpForm.enabled = res.data?.ntpEnabled === true
    ntpForm.server = res.data?.ntpServer || 'ntp.aliyun.com'
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    timeLoading.value = false
  }
}

function useBrowserTime() {
  timeTarget.value = formatDateTime(new Date())
}

function validateNtpServer(text) {
  const parts = String(text || '')
    .split(/[\s,;]+/)
    .map((item) => item.trim())
    .filter(Boolean)
  if (!parts.length) return '请填写 NTP 服务器'
  if (parts.length > 3) return '最多填写 3 个 NTP 服务器'
  const host = /^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)*[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$/
  const bad = parts.find((item) => !host.test(item) && !IPV4_RE.test(item))
  return bad ? `NTP 服务器「${bad}」格式不正确` : ''
}

async function saveNtp() {
  if (ntpForm.enabled) {
    const invalid = validateNtpServer(ntpForm.server)
    if (invalid) {
      proxy.$modal.msgWarning(invalid)
      return
    }
  }
  ntpSaving.value = true
  try {
    const res = await setNtp({ enabled: ntpForm.enabled, server: (ntpForm.server || '').trim() })
    proxy.$modal.msgSuccess(res.note || (ntpForm.enabled ? 'NTP 自动校时已开启' : 'NTP 自动校时已关闭'))
    await loadSystemTime()
  } catch (e) {
    // 失败原因已由请求拦截器弹出，这里不再重复提示
  } finally {
    ntpSaving.value = false
  }
}

async function saveSystemTime() {
  if (ntpForm.enabled) {
    proxy.$modal.msgWarning('请先关闭 NTP 自动校时，再手动设置时间')
    return
  }
  if (!/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(timeTarget.value || '')) {
    proxy.$modal.msgWarning('请选择要设置的时间')
    return
  }
  const target = new Date(timeTarget.value.replace(' ', 'T')).getTime()
  if (!Number.isFinite(target)) {
    proxy.$modal.msgWarning('时间格式不正确')
    return
  }
  // 与网关当前时间差得较大时先确认，避免手误把时间改飞
  if (Math.abs(target - (Date.now() + timeOffset.value)) > 60000) {
    try {
      await proxy.$modal.confirm(`确认将网关系统时间设置为 ${timeTarget.value}？消息与日志的时间都会随之变化。`)
    } catch (e) {
      return
    }
  }
  timeSaving.value = true
  try {
    const res = await setSystemTime({ datetime: timeTarget.value })
    proxy.$modal.msgSuccess(res.note || '系统时间已设置')
    await loadSystemTime()
  } catch (e) {
    // 失败原因已由请求拦截器弹出，这里不再重复提示
  } finally {
    timeSaving.value = false
  }
}

async function loadCore() {
  coreLoading.value = true
  try {
    const res = await getCoreParams()
    Object.assign(coreForm, res.data || {})
    coreNumbers.preservedDays = Number(coreForm['data_preserved_day_count'] || 30)
    coreNumbers.offlineThreshold = Number(coreForm['gateway.offline.threshold'] || 300)
    coreNumbers.tempRetainHours = Number(coreForm['gateway.temp.retain.hours'] || 24)
    coreNumbers.healthInterval = Number(coreForm['gateway.plugin.health.interval.seconds'] || 10)
    coreNumbers.healthTimeout = Number(coreForm['gateway.plugin.health.timeout.seconds'] || 3)
    coreNumbers.failureThreshold = Number(coreForm['gateway.plugin.health.failure.threshold'] || 3)
    coreNumbers.recoveryThreshold = Number(coreForm['gateway.plugin.health.recovery.threshold'] || 2)
    coreNumbers.maxRestarts = Number(coreForm['gateway.plugin.restart.maxAttempts'] || 3)
    coreSwitches.autorestart = String(coreForm['gateway.plugin.autorestart']) !== 'false'
    coreSwitches.autosync = String(coreForm['gateway.device.autosync']) === 'true'
    coreSwitches.syncRetry = String(coreForm['gateway.sync.retry.enabled']) !== 'false'
    const retryMax = Number(coreForm['gateway.sync.retry.max'])
    coreNumbers.syncRetryMax = Number.isFinite(retryMax) && coreForm['gateway.sync.retry.max'] !== '' ? retryMax : 5
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    coreLoading.value = false
  }
}

async function saveCore() {
  coreSaving.value = true
  try {
    await saveCoreParams({
      'gateway.name': coreForm['gateway.name'] || '',
      'gateway.code': coreForm['gateway.code'] || '',
      data_preserved_day_count: String(coreNumbers.preservedDays),
      'gateway.offline.threshold': String(coreNumbers.offlineThreshold),
      'gateway.temp.dir': coreForm['gateway.temp.dir'] || '',
      'gateway.temp.retain.hours': String(coreNumbers.tempRetainHours),
      'gateway.plugin.autorestart': String(coreSwitches.autorestart),
      'gateway.plugin.health.interval.seconds': String(coreNumbers.healthInterval),
      'gateway.plugin.health.timeout.seconds': String(coreNumbers.healthTimeout),
      'gateway.plugin.health.failure.threshold': String(coreNumbers.failureThreshold),
      'gateway.plugin.health.recovery.threshold': String(coreNumbers.recoveryThreshold),
      'gateway.plugin.restart.maxAttempts': String(coreNumbers.maxRestarts),
      'gateway.device.autosync': String(coreSwitches.autosync),
      'gateway.sync.retry.enabled': String(coreSwitches.syncRetry),
      'gateway.sync.retry.max': String(coreNumbers.syncRetryMax ?? 5)
    })
    proxy.$modal.msgSuccess('核心参数已保存')
  } catch (e) {
    // 失败原因已由请求拦截器弹出，这里不再重复提示
  } finally {
    coreSaving.value = false
  }
}

// ==================== 上级平台（多平台） ====================
const upstreamLoading = ref(false)
const upstreamList = ref([])
const upstreamAliveMap = ref({})
/** 各通道运行时详情：是否暂停、连续失败次数、最近一次失败原因 */
const upstreamRuntimeMap = ref({})
/** 投递队列概况：排队数、待重试数 */
const deliveryStatus = ref(null)
const upstreamOpen = ref(false)
const upstreamSaving = ref(false)
const upstreamTesting = ref(false)
const upstreamForm = ref({})
const upstreamCfg = ref({})

const PUSH_TYPE_META = {
  url: { label: 'HTTP直推', tag: 'success' },
  redis: { label: 'Redis队列', tag: 'warning' },
  mq: { label: 'RabbitMQ', tag: 'primary' }
}

function parseCfg(row) {
  if (!row?.config) return {}
  try {
    return JSON.parse(row.config)
  } catch {
    return {}
  }
}

/** 通道状态文字：连续失败触发保护后显示“暂停中”，其余沿用在线/断开 */
function upstreamStatusText(code) {
  if (upstreamAliveMap.value[code]) return '在线'
  const s = upstreamRuntimeMap.value[code]
  if (s?.paused) return '暂停中'
  return s?.consecutiveFailures > 0 ? '推送失败' : '断开'
}

/** 鼠标悬停时给出原因，便于现场排查 */
function upstreamStatusTip(code) {
  const s = upstreamRuntimeMap.value[code]
  if (!s || upstreamAliveMap.value[code]) return ''
  const parts = []
  if (s.paused) parts.push('连续失败过多，已暂停推送约 30 秒后自动恢复')
  if (s.consecutiveFailures > 0) parts.push(`连续失败 ${s.consecutiveFailures} 次`)
  if (s.lastError) parts.push(`最近失败原因：${s.lastError}`)
  return parts.join('；')
}

function upstreamTarget(row) {
  const c = parseCfg(row)
  if (row.pushType === 'url') {
    return (c.pushUrls || c.pushUrl || '(未配置URL)').toString().replace(/\n/g, ' ; ')
  }
  if (row.pushType === 'mq') {
    return `${c.ip || '-'}:${c.port || 5672} vhost=${c.vhost || '/'} queue=${c.queue || 'za_monitor'}`
  }
  if (row.pushType === 'redis') {
    return `${c.ip || '127.0.0.1'}:${c.port || 6379} db=${c.db || 6}`
  }
  return '-'
}

const statusReady = ref(false)

async function loadUpstream() {
  statusReady.value = false
  upstreamLoading.value = true
  try {
    const [upRes, statusRes, deliveryRes, cascadeRes] = await Promise.all([
      selectUpstream(),
      getUpstreamStatus().catch(() => ({ data: [] })),
      getDeliveryStatus().catch(() => ({ data: null })),
      listCascade({ pageNum: 1, pageSize: 100 }).catch(() => ({ rows: [] }))
    ])
    upstreamList.value = upRes.data || []
    const aliveMap = {}
    const runtimeMap = {}
    ;(statusRes.data || []).forEach((s) => {
      aliveMap[s.code] = s.alive
      runtimeMap[s.code] = s
    })
    upstreamAliveMap.value = aliveMap
    upstreamRuntimeMap.value = runtimeMap
    deliveryStatus.value = deliveryRes.data || null
    cascadeList.value = cascadeRes.rows || []
  } catch {
    /* 错误提示由请求拦截器统一弹出 */
  } finally {
    upstreamLoading.value = false
    nextTick(() => {
      statusReady.value = true
    })
  }
}

function openUpstreamDialog(row) {
  if (row) {
    upstreamForm.value = { id: row.id, name: row.name, code: row.code, pushType: row.pushType, status: row.status || '1', remark: row.remark }
    const saved = parseCfg(row)
    upstreamCfg.value = { vhost: '/', ...saved }
    // Redis 与 RabbitMQ 的队列名默认值不同，表单里分开存，避免切换推送方式时串值
    if (row.pushType === 'redis') {
      upstreamCfg.value.redisQueue = saved.queue || ''
      upstreamCfg.value.queue = 'za_monitor'
    }
  } else {
    upstreamForm.value = { id: null, name: '', code: '', pushType: 'url', status: '1', remark: '' }
    upstreamCfg.value = {
      pushUrls: '',
      ip: '',
      port: null,
      username: '',
      password: '',
      vhost: '/',
      queue: 'za_monitor',
      exchange: 'za',
      key: 'za',
      db: '6'
    }
  }
  upstreamOpen.value = true
}

function buildUpstreamPayload() {
  const c = upstreamCfg.value
  let cfg = {}
  if (upstreamForm.value.pushType === 'url') {
    cfg = { pushUrls: c.pushUrls || '' }
    if (c.timeout) cfg.timeout = Number(c.timeout)
  } else if (upstreamForm.value.pushType === 'mq') {
    cfg = {
      ip: c.ip,
      port: c.port,
      username: c.username,
      password: c.password,
      vhost: c.vhost || '/',
      queue: c.queue || 'za_monitor',
      exchange: c.exchange || 'za',
      key: c.key || 'za'
    }
  } else if (upstreamForm.value.pushType === 'redis') {
    cfg = { ip: c.ip || '127.0.0.1', port: String(c.port || 6379), password: c.password || '', db: String(c.db || 6) }
    if ((c.redisQueue || '').trim()) cfg.queue = c.redisQueue.trim()
  }
  return { ...upstreamForm.value, config: JSON.stringify(cfg) }
}

/** 推送地址：每行一个或英文逗号分隔 */
function splitPushUrls(text) {
  return String(text || '')
    .split(/[\n,]/)
    .map((s) => s.trim())
    .filter(Boolean)
}
/** 推送通道参数校验（这些字段不在 el-form 的 model 里，单独校验）；返回错误文案，正确返回空串 */
function validateUpstreamCfg() {
  const c = upstreamCfg.value
  const type = upstreamForm.value.pushType
  if (type === 'url') {
    const urls = splitPushUrls(c.pushUrls)
    if (!urls.length) return '请填写至少一个推送地址'
    const bad = urls.find((u) => !/^https?:\/\/[^\s/]+/i.test(u))
    if (bad) return `推送地址「${bad}」不是合法的 http/https 地址`
  } else if (type === 'mq') {
    if (!(c.ip || '').trim()) return '请填写 MQ 地址'
  } else if (type === 'redis') {
    if (c.db !== undefined && c.db !== null && String(c.db).trim() !== '' && !/^\d+$/.test(String(c.db).trim())) {
      return 'Redis 库编号必须是非负整数'
    }
  }
  return ''
}

async function saveUpstream() {
  try {
    await proxy.$refs['upstreamFormRef'].validate()
  } catch (e) {
    return
  }
  const invalid = validateUpstreamCfg()
  if (invalid) {
    proxy.$modal.msgWarning(invalid)
    return
  }
  upstreamSaving.value = true
  try {
    const payload = buildUpstreamPayload()
    if (payload.id) {
      await updateUpstream(payload)
    } else {
      await addUpstream(payload)
    }
    proxy.$modal.msgSuccess('保存成功，推送通道已热重载')
    upstreamOpen.value = false
    await loadUpstream()
  } catch {
    /* 错误提示由请求拦截器统一弹出，保留弹窗内容便于修改后重试 */
  } finally {
    upstreamSaving.value = false
  }
}

async function toggleUpstream(row) {
  if (!statusReady.value || !row?.id) return
  try {
    await updateUpstream({ id: row.id, code: row.code, status: row.status })
    proxy.$modal.msgSuccess(row.status === '1' ? '已启用，推送通道已重载' : '已停用')
    await loadUpstream()
  } catch (e) {
    row.status = row.status === '1' ? '0' : '1'
  }
}

async function testUpstreamForm() {
  const invalid = validateUpstreamCfg()
  if (invalid) {
    proxy.$modal.msgWarning(invalid)
    return
  }
  upstreamTesting.value = true
  try {
    const res = await testUpstream(buildUpstreamPayload())
    proxy.$modal.msgSuccess(res.msg || '连接成功')
  } catch (e) {
  } finally {
    upstreamTesting.value = false
  }
}

function deleteUpstream(row) {
  proxy.$modal
    .confirm(`确认删除上级平台「${row.name}」？删除后消息不再同步至该平台。`)
    .then(() => delUpstream(row.id))
    .then(() => {
      proxy.$modal.msgSuccess('删除成功')
      loadUpstream()
    })
    .catch(() => {})
}

// ==================== 上级平台：级联 ====================
const cascadeList = ref([])
const cascadeOpen = ref(false)
const cascadeSaving = ref(false)
const cascadeForm = ref({})

function openCascadeDialog(row) {
  cascadeForm.value = row
    ? { id: row.id, name: row.name, code: row.code, ip: row.ip, status: row.status || '0' }
    : { id: null, name: '', code: '', ip: '', status: '1' }
  cascadeOpen.value = true
}

async function saveCascade() {
  try {
    await proxy.$refs['cascadeFormRef'].validate()
  } catch (e) {
    return
  }
  cascadeSaving.value = true
  try {
    if (cascadeForm.value.id) {
      await updateCascade(cascadeForm.value)
    } else {
      await addCascade(cascadeForm.value)
    }
    proxy.$modal.msgSuccess('保存成功')
    cascadeOpen.value = false
    await loadUpstream()
  } catch (e) {
    // 失败原因已由请求拦截器弹出，这里不再重复提示
  } finally {
    cascadeSaving.value = false
  }
}

async function toggleCascade(row) {
  if (!statusReady.value || !row?.id) return
  try {
    await updateCascade({ id: row.id, code: row.code, status: row.status })
    proxy.$modal.msgSuccess(row.status === '1' ? '已启用' : '已停用')
  } catch (e) {
    row.status = row.status === '1' ? '0' : '1'
  }
}

function deleteCascade(row) {
  proxy.$modal
    .confirm(`确认删除级联平台「${row.name}」？`)
    .then(() => delCascade(row.id))
    .then(() => {
      proxy.$modal.msgSuccess('删除成功')
      loadUpstream()
    })
    .catch(() => {})
}

// ==================== 初始化 ====================
onMounted(() => {
  loadNetwork()
  loadCore()
  loadSystemTime()
  loadUpstream()
  // 时钟走秒：每秒重算一次显示，时间本身来自网关与本地的差值
  timeTimer = setInterval(() => {
    timeNow.value = Date.now()
  }, 1000)
})
onUnmounted(() => {
  if (timeTimer) clearInterval(timeTimer)
})
</script>

<style scoped>
.settings-tabs {
  padding: 0 18px;
}
.settings-tabs :deep(.el-tabs__content) {
  padding-bottom: 16px;
}
.tab-body {
  padding-top: 4px;
}
.tab-foot {
  margin-top: 14px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.mb14 {
  margin-bottom: 14px;
}
.mt12 {
  margin-top: 12px;
}
.tab-note {
  margin: 12px 2px 0;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.6;
}

/* ---------- 网卡 ---------- */
.nic-tabs {
  padding: 0 18px;
}
.nic-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.nic-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #94a3b8;
}
.nic-dot.on {
  background: #16a34a;
}
.nic-pane {
  padding-bottom: 4px;
}
.nic-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.nic-name {
  color: #0f172a;
  font-size: 14px;
  font-weight: 600;
}
.nic-sub {
  margin-top: 2px;
  color: #94a3b8;
  font-size: 12px;
}
.nic-foot {
  padding: 0 18px 14px;
}
.nic-mode {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
}
.nic-mode > span {
  color: #334155;
  font-size: 13px;
  font-weight: 500;
}
.nic-fields {
  display: grid;
  grid-template-columns: repeat(1, minmax(0, 1fr));
  max-width: 300px;
  gap: 12px 14px;
  margin-top: 14px;
}
.nic-fields label {
  display: flex;
  flex-direction: column;
  gap: 6px;
  color: #64748b;
  font-size: 12px;
  font-weight: 500;
}

/* ---------- 系统时间 ---------- */
.time-card {
  margin-bottom: 14px;
}
.time-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 16px 18px 12px;
}
.time-kicker {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #64748b;
  font-size: 13px;
}
.time-value {
  margin-top: 4px;
  color: #0f172a;
  font-size: 28px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.4px;
  line-height: 1.2;
}
.time-meta {
  margin-top: 4px;
  color: #94a3b8;
  font-size: 12px;
}
.time-ntp {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}
.ntp-switch {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: #334155;
  font-size: 13px;
  font-weight: 500;
}
.time-ntp :deep(.el-input) {
  width: 280px;
}
.time-manual {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 0 18px 14px;
}
.time-manual-note {
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.5;
}

/* ---------- 核心参数：一次只展开一组 ---------- */
.core-tabs {
  padding: 0 18px;
}
.set-list {
  padding: 4px 0 8px;
}
.set-row {
  align-items: center;
  gap: 16px;
  min-height: 58px;
  padding: 10px 0;
  border-top: 1px solid #f1f5f9;
}
.set-row:first-child {
  border-top: 0;
}
.set-text {
  min-width: 0;
}
.set-name {
  color: #0f172a;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.4;
}
.set-hint {
  margin-top: 2px;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.45;
}
.storage-note {
  margin: 0 0 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  line-height: 1.6;
}
.set-row :deep(.el-input) {
  flex: 0 0 230px;
  width: 230px;
}
.set-row :deep(.el-input-number) {
  flex: 0 0 148px;
  width: 148px;
}
/* 数字框内部的输入框跟着外层走，避免被上面的 230px 撑破边框 */
.set-row :deep(.el-input-number .el-input) {
  flex: 1 1 auto;
  width: 100%;
}
.set-row :deep(.el-input-number .el-input__inner) {
  text-align: left;
}
.set-row :deep(.el-switch) {
  flex: none;
}

@media (max-width: 720px) {
  .time-main,
  .time-ntp,
  .time-manual,
  .nic-mode,
  .set-row {
    flex-direction: column;
    align-items: stretch;
  }
  .time-ntp,
  .time-manual {
    justify-content: flex-start;
  }
  .time-ntp :deep(.el-input) {
    width: 100%;
  }
  .nic-fields {
    grid-template-columns: 1fr;
  }
  .set-row :deep(.el-input),
  .set-row :deep(.el-input-number) {
    flex-basis: auto;
    width: 100%;
  }
}
.dialog-form :deep(.el-form-item__content) {
  min-width: 0;
}
.dialog-form :deep(.el-col .el-form-item) {
  width: 100%;
}
</style>
