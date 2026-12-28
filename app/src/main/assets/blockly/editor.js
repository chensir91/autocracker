/* autocracker 积木编辑器（v3.69）
 * 使用离线 Blockly；积木 type 与 Kotlin 端 FlowTypes 一致。
 * 与 Android 通信：
 *   window.Android.onEditorReady()
 *   window.Android.onSave(name, flowJson, proceduresJson)
 *   window.Android.onTestRun(name, flowJson, proceduresJson)
 *   window.Android.onClose(json, name, proceduresJson)   // json 为空表示没改动
 *   window.Android.onFlowChanged(json, name, proceduresJson)  // 真正编辑时的草稿
 * 由 Android 调用：
 *   editor.loadFlow(blocksJson, name, canTest, proceduresJson)
 *   editor.getFlowJson() / editor.getProceduresJson()
 *   editor.getDirtyJson() / editor.getDirtyState()
 */
(function () {
  'use strict';

  function fieldInput(name, text) {
    return { type: 'field_input', name: name, text: text || '' };
  }

  function dropdown(name, options) {
    return { type: 'field_dropdown', name: name, options: options };
  }

  function inputValue(name, check) {
    return { type: 'input_value', name: name, check: check };
  }

  function simple(type, label, args, colour) {
    BLOCK_TITLES[type] = titleOf(label);
    return {
      type: type,
      message0: label,
      args0: args,
      colour: colour,
      previousStatement: null,
      nextStatement: null,
      tooltip: ''
    };
  }

  function condition(type, label, args, colour) {
    BLOCK_TITLES[type] = titleOf(label);
    return {
      type: type,
      message0: label,
      args0: args,
      colour: colour || 160,
      output: 'Boolean',
      tooltip: ''
    };
  }

  // 颜色规则：界面上显示代表色的 #RRGGBB，存的值还是规则名（执行器按名字取规则）
  var RULE_HEX = {
    'START黄字': '#EACC28',
    '开始唤醒灰': '#625D5D',
    '今日配给黄': '#F0BE28',
    '弹窗X灰圆': '#666666',
    '确认按钮白': '#FFFFFF',
    '蓝底铃铛': '#28A0E6',
    '橙色收取': '#DC6E28',
    '已收灰': '#6E6E6E',
    '访问下位橙': '#E66E28',
    '公招空槽蓝': '#0AA0E6',
    '公招确认蓝': '#2888E6',
    '购买物品橙': '#E66E1E',
    '任务收集蓝': '#288CE6',
    'NEW红': '#821E28',
    '快捷置入橙': '#D26E28'
  };
  var RULE_OPTIONS = Object.keys(RULE_HEX).map(function (k) { return [RULE_HEX[k], k]; });

  var MODULE_OPTIONS = [
    ['进游戏', 'ENTER_GAME'],
    ['关弹窗', 'CLEAR_POPUPS'],
    ['清基建', 'BASE_COLLECT'],
    ['线索收集', 'CLUE_COLLECT'],
    ['好友线索交流', 'CLUE_EXCHANGE'],
    ['好友访问', 'FRIEND_VISIT'],
    ['公招', 'RECRUIT'],
    ['信用商店', 'CREDIT_SHOP'],
    ['刷1-7', 'BATTLE_1_7'],
    ['领任务', 'MISSION']
  ];

  var ON_MISSING = [['跳过', 'skip'], ['点兜底坐标', 'fallback'], ['报错停止', 'error']];
  var ON_MISSING_LOOP = [['跳过', 'skip'], ['跳出循环', 'break'], ['报错停止', 'error']];

  var ACTION = 210;
  var RECOG = 160;
  var CTRL = 45;
  var MODULE_COLOUR = 280;

  var BLOCK_TITLES = {};
  function titleOf(label) {
    var head = String(label).split(/%\d+/)[0];
    return head.replace(/[「」（）()%：:，,。]/g, '').replace(/\s+/g, ' ').trim().slice(0, 14);
  }

  var VALUE_COLOUR = 265;
  var START_COLOUR = 130;
  var PROC_COLOUR = 290;

  var defs = [
    // ============ 值积木（v3.68） ============
    {
      type: 'v_coord', message0: '坐标 x:%1 y:%2', args0: [
        fieldInput('x', '50'), fieldInput('y', '50')
      ], colour: VALUE_COLOUR, output: 'Coord', tooltip: '坐标（屏幕百分比）'
    },
    {
      type: 'v_area', message0: '区域 左:%1 上:%2 右:%3 下:%4', args0: [
        fieldInput('l', '0'), fieldInput('t', '0'), fieldInput('r', '100'), fieldInput('b', '100')
      ], colour: VALUE_COLOUR, output: 'Area', tooltip: '区域（屏幕百分比）'
    },
    {
      type: 'v_color', message0: '颜色 %1', args0: [
        fieldInput('color', '#FFFFFF')
      ], colour: VALUE_COLOUR, output: 'Color', tooltip: '颜色值（#RRGGBB）'
    },
    {
      type: 'v_text', message0: '文字 %1', args0: [
        fieldInput('text', '文字')
      ], colour: VALUE_COLOUR, output: 'String', tooltip: '文字值（可接在 OCR 文字输入里）'
    },
    {
      type: 'v_param', message0: '参数 %1', args0: [
        fieldInput('name', '参数名')
      ], colour: PROC_COLOUR, output: null, tooltip: '在定义积木里读取参数值'
    },

    // ============ 动作 ============
    simple('ac_click', '点击 %1', [inputValue('COORD', 'Coord')], ACTION),
    simple('ac_long_press', '长按 %1 %2 毫秒', [
      inputValue('COORD', 'Coord'), fieldInput('duration', '500')
    ], ACTION),
    simple('ac_wait', '等待 %1 毫秒', [
      fieldInput('ms', '1000')
    ], ACTION),
    simple('ac_swipe', '滑动 %1 → %2 %3 毫秒', [
      inputValue('FROM', 'Coord'), inputValue('TO', 'Coord'), fieldInput('duration', '300')
    ], ACTION),
    simple('ac_drag', '长按拖动 %1 → %2 %3 毫秒', [
      inputValue('FROM', 'Coord'), inputValue('TO', 'Coord'), fieldInput('duration', '500')
    ], ACTION),
    simple('ac_multi_click', '连点 %1 %2 次 间隔 %3 毫秒', [
      inputValue('COORD', 'Coord'), fieldInput('count', '2'), fieldInput('interval', '300')
    ], ACTION),
    simple('ac_wait_pixel', '等待颜色 %1 在 %2 容差 %3 最多 %4 毫秒', [
      inputValue('COLOR', 'Color'), inputValue('COORD', 'Coord'),
      fieldInput('tolerance', '30'), fieldInput('timeout', '30000')
    ], RECOG),
    simple('ac_press_back', '按返回键', [], ACTION),
    simple('ac_log', '日志：%1', [
      fieldInput('text', '说明文字')
    ], ACTION),

    // ============ 识别 / 等待 ============
    simple('ac_wait_ocr', '等待文字「%1」在 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ], RECOG),
    simple('ac_click_ocr', '点击文字「%1」在 %2 最多 %3 毫秒 每 %4 毫秒；找不到 %5 点 %6', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500'),
      dropdown('on_missing', ON_MISSING), inputValue('FALLBACK', 'Coord')
    ], RECOG),
    simple('ac_click_ocr_confirmed', '确认文字「%1」在 %2 后点击 %3 最多 %4 毫秒', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area'),
      inputValue('POINT', 'Coord'), fieldInput('timeout', '5000')
    ], RECOG),
    simple('ac_click_color', '颜色 %1 在 %2 最多 %3 毫秒 每 %4 毫秒（密度≥%5 排除 %6）；找不到 %7 点 %8', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '0'), fieldInput('interval', '300'),
      fieldInput('min', ''), inputValue('EXCLUDE', 'Area'),
      dropdown('on_missing', ON_MISSING), inputValue('FALLBACK', 'Coord')
    ], RECOG),
    simple('ac_wait_color', '等待颜色 %1 在 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ], RECOG),
    simple('ac_click_ocr_or_color', '点文字「%1」在 %2 最多 %3 毫秒；否则点颜色 %4 在 %5（等 %6 毫秒再试）；都没有 %7', [
      inputValue('TEXT', 'String'), inputValue('OCR_AREA', 'Area'),
      fieldInput('timeout', '10000'), inputValue('COLOR', 'Color'),
      inputValue('COLOR_AREA', 'Area'), fieldInput('retry_ms', '0'),
      dropdown('on_missing', ON_MISSING_LOOP)
    ], RECOG),
    simple('ac_click_special_tag', '点击优先标签（高级资深干员>…）', [], RECOG),
    simple('ac_wait_loading', '等游戏加载完，最多 %1 毫秒', [
      fieldInput('timeout', '90000')
    ], RECOG),
    simple('ac_wait_battle_end', '等「行动结束」，最多 %1 毫秒', [
      fieldInput('timeout', '120000')
    ], RECOG),
    simple('ac_wait_main_screen', '等主界面，最多 %1 毫秒', [
      fieldInput('timeout', '4000')
    ], RECOG),
    simple('ac_ensure_screen', '确认界面「%1」特征 %2 最多 %3 毫秒', [
      fieldInput('desc', '主界面'),
      fieldInput('features', '任务|55,74,68,93;基建|71,78,82,95'),
      fieldInput('timeout', '30000')
    ], RECOG),

    {
      type: 'ac_number',
      message0: '数字 %1',
      args0: [fieldInput('value', '0')],
      colour: RECOG,
      output: 'Number'
    },
    {
      type: 'ac_round',
      message0: '第几轮',
      colour: RECOG,
      output: 'Number'
    },

    // ============ 控制 ============
    {
      type: 'ac_if', message0: '如果 %1', args0: [
        { type: 'input_value', name: 'COND', check: 'Boolean' }
      ], message1: '那么 %1', args1: [
        { type: 'input_statement', name: 'DO' }
      ], message2: '否则 %1', args2: [
        { type: 'input_statement', name: 'ELSE' }
      ], colour: CTRL, previousStatement: null, nextStatement: null
    },
    {
      type: 'ac_while', message0: '当 %1 成立时重复', args0: [
        { type: 'input_value', name: 'COND', check: 'Boolean' }
      ], message1: '执行 %1', args1: [
        { type: 'input_statement', name: 'DO' }
      ], colour: CTRL, previousStatement: null, nextStatement: null
    },
    {
      type: 'ac_repeat', message0: '重复 %1 次', args0: [
        fieldInput('times', '3')
      ], message1: '执行 %1', args1: [
        { type: 'input_statement', name: 'DO' }
      ], colour: CTRL, previousStatement: null, nextStatement: null
    },
    simple('ac_break', '跳出循环', [], CTRL),
    simple('ac_end_module', '结束本模块（继续下一步）', [], CTRL),
    simple('ac_stop', '报错并停止流程', [], CTRL),
    simple('ac_call_module', '执行模块 %1', [
      dropdown('module', MODULE_OPTIONS)
    ], MODULE_COLOUR),

    // ============ 条件 ============
    condition('cond_ocr_exists', '识别到文字「%1」在 %2', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area')
    ]),
    condition('cond_ocr_wait', '等到文字「%1」在 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ]),
    condition('cond_ocr_wait_any', '等到文字之一「%1」（|分隔）在 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      inputValue('TEXT', 'String'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '3000'), fieldInput('interval', '300')
    ]),
    condition('cond_color_exists', '识别到颜色 %1 在 %2', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area')
    ]),
    condition('cond_color_wait', '等到颜色 %1 在 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ]),
    condition('cond_color_ratio', '颜色 %1 在 %2 占比超过 %3', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area'),
      fieldInput('min', '0.2')
    ]),
    condition('cond_color_dense', '颜色 %1 在 %2 密集出现 密度≥%3 排除 %4', [
      inputValue('COLOR', 'Color'), inputValue('AREA', 'Area'),
      fieldInput('min', '0.08'), inputValue('EXCLUDE', 'Area')
    ]),
    condition('cond_brightness', '区域 %1 平均亮度 %2 %3', [
      inputValue('AREA', 'Area'),
      dropdown('op', [['大于', '>'], ['小于', '<']]),
      fieldInput('value', '170')
    ]),
    condition('cond_main_screen', '当前在主界面', []),
    condition('cond_loading', '当前是加载画面', []),
    condition('cond_special_tag_exists', '识别到优先标签', []),
    condition('cond_refresh_available', '「刷新标签」可用（次数未用完）', []),
    {
      type: 'cond_num_cmp', message0: '数值 %1 %2 数值 %3', args0: [
        { type: 'input_value', name: 'A', check: 'Number' },
        dropdown('op', [['≥', 'ge'], ['≤', 'le'], ['>', 'gt'], ['<', 'lt'], ['=', 'eq']]),
        { type: 'input_value', name: 'B', check: 'Number' }
      ], colour: RECOG, output: 'Boolean'
    },
    {
      type: 'cond_ocr_num_cmp',
      message0: 'OCR数字（%1 %2）%3 OCR数字（%4 %5）', args0: [
        dropdown('mode_a', [['第一个数字', 'first'], ['卡片价（最右块）', 'card']]),
        inputValue('AREA_A', 'Area'),
        dropdown('op', [['>', 'gt'], ['≥', 'ge'], ['<', 'lt'], ['≤', 'le']]),
        dropdown('mode_b', [['第一个数字', 'first'], ['卡片价（最右块）', 'card']]),
        inputValue('AREA_B', 'Area')
      ], colour: RECOG, output: 'Boolean'
    },
    {
      type: 'cond_and', message0: '%1 且 %2', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' },
        { type: 'input_value', name: 'B', check: 'Boolean' }
      ], colour: RECOG, output: 'Boolean'
    },
    {
      type: 'cond_or', message0: '%1 或 %2', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' },
        { type: 'input_value', name: 'B', check: 'Boolean' }
      ], colour: RECOG, output: 'Boolean'
    },
    {
      type: 'cond_not', message0: '不是 %1', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' }
      ], colour: RECOG, output: 'Boolean'
    },
    condition('cond_true', '真', []),
    condition('cond_false', '假', [])
  ];

  // v3.69：OCR 文字改成值积木输入；新拖出来的积木等创建完成后补一个文字影子块作默认值
  var TEXT_DEFAULTS = {
    ac_wait_ocr: '基建', ac_click_ocr: '基建', ac_click_ocr_confirmed: '首页',
    ac_click_ocr_or_color: '访问下位',
    cond_ocr_exists: '基建', cond_ocr_wait: '基建', cond_ocr_wait_any: '获得物资|获得信用'
  };

  Blockly.defineBlocksWithJsonArray(defs);

  BLOCK_TITLES['v_coord'] = '坐标';
  BLOCK_TITLES['v_area'] = '区域坐标';
  BLOCK_TITLES['v_color'] = '颜色值';
  BLOCK_TITLES['ac_if'] = '如果';
  BLOCK_TITLES['ac_while'] = '当…成立时重复';
  BLOCK_TITLES['ac_repeat'] = '重复 N 次';
  BLOCK_TITLES['cond_num_cmp'] = '数值比较';
  BLOCK_TITLES['cond_ocr_num_cmp'] = 'OCR 数字比较';
  BLOCK_TITLES['ac_number'] = '数字';
  BLOCK_TITLES['ac_round'] = '第几轮';
  BLOCK_TITLES['cond_and'] = '且';
  BLOCK_TITLES['cond_or'] = '或';
  BLOCK_TITLES['cond_not'] = '不是';
  BLOCK_TITLES['flow_start'] = '当流程开始';
  BLOCK_TITLES['proc_def'] = '定义积木';
  BLOCK_TITLES['proc_call'] = '调用积木';
  BLOCK_TITLES['v_param'] = '参数';
  BLOCK_TITLES['v_text'] = '文字';

  // ============ v3.69 开始积木 / 定义积木 ============
  var PROC_TYPE_OPTIONS = [
    ['数字', 'number'], ['文字', 'text'], ['坐标', 'coord'], ['区域', 'area'], ['颜色', 'color']
  ];
  function makeBlockId(prefix) {
    return (prefix || 'id') + Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
  }
  function typeLabel(t) {
    for (var i = 0; i < PROC_TYPE_OPTIONS.length; i++) {
      if (PROC_TYPE_OPTIONS[i][1] === t) return PROC_TYPE_OPTIONS[i][0];
    }
    return '数字';
  }
  function paramCheck(t) {
    if (t === 'number') return 'Number';
    if (t === 'text') return 'String';
    if (t === 'coord') return 'Coord';
    if (t === 'area') return 'Area';
    if (t === 'color') return 'Color';
    return null;
  }
  function normalizeParams(list) {
    var out = [], used = {};
    (list || []).forEach(function (p, i) {
      var name = p && p.name != null ? String(p.name).trim() : '';
      if (!name) name = '参数' + (i + 1);
      var base = name, n = 2;
      while (used[name]) { name = base + '_' + n; n++; }
      used[name] = true;
      var t = p && p.type ? String(p.type) : 'number';
      if (!paramCheck(t)) t = 'number';
      out.push({ name: name, type: t });
    });
    return out;
  }
  function sameParamList(a, b) {
    if (!a || !b || a.length !== b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (String(a[i].name) !== String(b[i].name) || String(a[i].type) !== String(b[i].type)) return false;
    }
    return true;
  }
  function addDefaultTextBlock(b, tries) {
    if (!b || TEXT_DEFAULTS[b.type] === undefined) return;
    tries = tries || 0;
    setTimeout(function () {
      try {
        if (!b || (b.isDisposed && b.isDisposed())) return;
        if (tries < 20 && b.isDragging && b.isDragging()) {
          addDefaultTextBlock(b, tries + 1);
          return;
        }
        var inp = b.getInput('TEXT');
        if (!inp || !inp.connection) return;
        if (inp.connection.targetBlock()) return;
        var txt = Blockly.serialization.blocks.append(
          { type: 'v_text', fields: { text: TEXT_DEFAULTS[b.type] } }, workspace
        );
        if (txt && txt.outputConnection) {
          inp.connection.connect(txt.outputConnection);
        }
      } catch (e) {}
    }, tries ? 100 : 0);
  }

  function getProcDefs() {
    var out = [];
    if (!workspace) return out;
    try {
      workspace.getTopBlocks(true).forEach(function (b) { if (b.type === 'proc_def') out.push(b); });
    } catch (e) {}
    return out;
  }
  function findProcById(id) {
    if (!id) return null;
    var defs = getProcDefs();
    for (var i = 0; i < defs.length; i++) {
      if (defs[i].procId_ === id) return defs[i];
    }
    return null;
  }
  function getProcOptions() {
    var opts = [], have = {};
    getProcDefs().forEach(function (b) {
      var id = b.procId_ || '';
      if (!id) return;
      var name = '';
      try { name = String(b.getFieldValue('name') || '').trim(); } catch (e) {}
      if (!name) name = '未命名积木';
      if (!have[id]) {
        opts.push([name, id]);
        have[id] = true;
      }
    });
    if (workspace) {
      workspace.getAllBlocks(false).forEach(function (b) {
        if (b.type !== 'proc_call') return;
        var f = b.getField('proc');
        var v = f ? f.getValue() : '';
        if (v && !have[v]) {
          opts.push(['⚠ 定义丢失：' + v, v]);
          have[v] = true;
        }
      });
    }
    if (!opts.length) opts.push(['（还没有定义积木）', '']);
    return opts;
  }

  Blockly.Blocks['flow_start'] = {
    init: function () {
      this.jsonInit({
        message0: '当流程开始',
        colour: START_COLOUR,
        nextStatement: null,
        tooltip: '流程从这里开始，步骤接在下面'
      });
      this.hat = 'cap';
    }
  };

  Blockly.Blocks['proc_def'] = {
    init: function () {
      this.procId_ = makeBlockId('p');
      this.procParams_ = [];
      this.appendDummyInput('HEAD')
        .appendField('定义积木')
        .appendField(new Blockly.FieldTextInput('新积木'), 'name');
      this.appendDummyInput('SUMMARY')
        .appendField(new Blockly.FieldLabel('参数：无（全局）'), 'summary');
      this.appendStatementInput('DO');
      this.setColour(PROC_COLOUR);
      this.setPreviousStatement(false);
      this.setNextStatement(false);
      this.setTooltip('全局定义积木：所有方案和模块都能调用');
      this.hat = 'cap';
    },
    saveExtraState: function () {
      return { id: this.procId_, params: this.procParams_ };
    },
    loadExtraState: function (state) {
      if (state && typeof state === 'object') {
        if (state.id) this.procId_ = String(state.id);
        if (Array.isArray(state.params)) this.procParams_ = normalizeParams(state.params);
      }
      this.refreshProcSummary_();
    },
    refreshProcSummary_: function () {
      var f = this.getField('summary');
      if (!f) return;
      var p = normalizeParams(this.procParams_);
      var body = p.length
        ? p.map(function (x) { return x.name + '(' + typeLabel(x.type) + ')'; }).join(', ')
        : '无';
      f.setValue('参数：' + body + '（全局）');
      if (this.rendered) { try { this.queueRender(); } catch (e) {} }
    }
  };

  Blockly.Blocks['proc_call'] = {
    init: function () {
      this.paramSig_ = [];
      this.appendDummyInput('HEAD')
        .appendField('调用')
        .appendField(new Blockly.FieldDropdown(getProcOptions), 'proc');
      this.setColour(PROC_COLOUR);
      this.setPreviousStatement(true);
      this.setNextStatement(true);
      this.setInputsInline(true);
      this.setTooltip('调用全局定义积木；参数插槽会随定义变化');
      var field = this.getField('proc');
      if (field) {
        field.setValidator((function (blk) {
          return function (v) {
            if (blk && !loadingFlow && !procRefreshing) {
              setTimeout(function () {
                try {
                  if (blk && !(blk.isDisposed && blk.isDisposed())) blk.refreshProcShape_(v);
                } catch (e) {}
              }, 0);
            }
            return v;
          };
        })(this));
      }
      try { this.refreshProcShape_(); } catch (e) {}
    },
    saveExtraState: function () {
      return { params: this.paramSig_ || [] };
    },
    loadExtraState: function (state) {
      var params = [];
      if (state && Array.isArray(state.params)) params = normalizeParams(state.params);
      this.rebuildProcInputs(params);
    },
    rebuildProcInputs: function (params) {
      var oldBlocks = [];
      var oldSig = this.paramSig_ || [];
      for (var i = 0; i < oldSig.length; i++) {
        var oi = this.getInput('ARG_' + i);
        if (oi && oi.connection) {
          var tb = oi.connection.targetBlock();
          if (tb) {
            if (!tb.isShadow || !tb.isShadow()) oldBlocks[i] = tb;
            try { oi.connection.disconnect(); } catch (e) {}
          }
        }
      }
      for (var j = 0; j < 32; j++) {
        if (this.getInput('ARG_' + j)) this.removeInput('ARG_' + j);
      }
      this.paramSig_ = normalizeParams(params);
      for (var k = 0; k < this.paramSig_.length; k++) {
        var p = this.paramSig_[k];
        var inp = this.appendValueInput('ARG_' + k).setCheck(paramCheck(p.type));
        inp.appendField((p.name || ('参数' + (k + 1))) + '：');
        if (oldBlocks[k] && oldBlocks[k].outputConnection) {
          try { inp.connection.connect(oldBlocks[k].outputConnection); } catch (e) {}
        }
      }
      // 动态加/删输入后要重新初始化字段 SVG，再排队重绘（否则真机上
      // Drawer.layoutField_ 会拿到 null 的 field.getSvgRoot() 报错）
      if (this.rendered) {
        try { this.initSvg(); } catch (e) {}
        try { this.queueRender(); } catch (e) {}
      }
    },
    refreshProcShape_: function (procId) {
      var id = '';
      try { id = (procId !== undefined ? procId : this.getFieldValue('proc')) || ''; } catch (e) {}
      var def = findProcById(id);
      var params = def ? normalizeParams(def.procParams_) : (this.paramSig_ || []);
      if (!sameParamList(params, this.paramSig_)) {
        this.rebuildProcInputs(params);
      }
    }
  };

  var procRefreshing = false;

  function refreshProcCatalog() {
    if (!workspace || loadingFlow || procRefreshing) return;
    procRefreshing = true;
    var deferred = false;
    try {
      workspace.getAllBlocks(false).forEach(function (cb) {
        if (cb.type !== 'proc_call') return;
        if (cb.isDragging && cb.isDragging()) { deferred = true; return; }
        var f = cb.getField('proc');
        if (!f) return;
        f.generatedOptions = null;
        var opts = f.getOptions(true);
        var v = f.getValue();
        var found = null;
        for (var i = 0; i < opts.length; i++) {
          if (opts[i][1] === v) { found = opts[i]; break; }
        }
        if (!found && opts.length) {
          v = opts[0][1];
          f.setValue(v);
        } else if (found) {
          f.selectedOption = found;
          if (typeof f.forceRerender === 'function') f.forceRerender();
        }
        try { cb.refreshProcShape_(); } catch (e) {}
      });
    } finally {
      procRefreshing = false;
      if (deferred) scheduleProcRefresh();
    }
  }

  var procRefreshTimer = null;
  function scheduleProcRefresh() {
    if (loadingFlow || procRefreshing) return;
    if (procRefreshTimer) clearTimeout(procRefreshTimer);
    procRefreshTimer = setTimeout(function () {
      procRefreshTimer = null;
      refreshProcCatalog();
    }, 80);
  }

  var toolbox = {
    kind: 'categoryToolbox',
    contents: [
      {
        kind: 'category', name: '开始', colour: String(START_COLOUR),
        contents: [
          { kind: 'block', type: 'flow_start' }
        ]
      },
      {
        kind: 'category', name: '动作', colour: String(ACTION),
        contents: [
          { kind: 'block', type: 'ac_click' },
          { kind: 'block', type: 'ac_long_press' },
          { kind: 'block', type: 'ac_wait' },
          { kind: 'block', type: 'ac_swipe' },
          { kind: 'block', type: 'ac_drag' },
          { kind: 'block', type: 'ac_multi_click' },
          { kind: 'block', type: 'ac_wait_pixel' },
          { kind: 'block', type: 'ac_press_back' },
          { kind: 'block', type: 'ac_log' }
        ]
      },
      {
        kind: 'category', name: '识别', colour: String(RECOG),
        contents: [
          { kind: 'block', type: 'ac_wait_ocr' },
          { kind: 'block', type: 'ac_click_ocr' },
          { kind: 'block', type: 'ac_click_ocr_confirmed' },
          { kind: 'block', type: 'ac_click_color' },
          { kind: 'block', type: 'ac_click_ocr_or_color' },
          { kind: 'block', type: 'ac_wait_color' },
          { kind: 'block', type: 'ac_click_special_tag' },
          { kind: 'block', type: 'ac_wait_loading' },
          { kind: 'block', type: 'ac_wait_battle_end' },
          { kind: 'block', type: 'ac_wait_main_screen' },
          { kind: 'block', type: 'ac_ensure_screen' }
        ]
      },
      {
        kind: 'category', name: '控制', colour: String(CTRL),
        contents: [
          { kind: 'block', type: 'ac_if' },
          { kind: 'block', type: 'ac_while' },
          { kind: 'block', type: 'ac_repeat' },
          { kind: 'block', type: 'ac_break' },
          { kind: 'block', type: 'ac_end_module' },
          { kind: 'block', type: 'ac_stop' },
          { kind: 'block', type: 'ac_call_module' }
        ]
      },
      {
        kind: 'category', name: '数据', colour: String(VALUE_COLOUR),
        contents: [
          { kind: 'block', type: 'v_coord' },
          { kind: 'block', type: 'v_area' },
          { kind: 'block', type: 'v_color' },
          { kind: 'block', type: 'v_text' },
          { kind: 'block', type: 'ac_number' },
          { kind: 'block', type: 'ac_round' }
        ]
      },
      {
        kind: 'category', name: '条件', colour: String(RECOG),
        contents: [
          { kind: 'block', type: 'cond_ocr_exists' },
          { kind: 'block', type: 'cond_ocr_wait' },
          { kind: 'block', type: 'cond_ocr_wait_any' },
          { kind: 'block', type: 'cond_color_exists' },
          { kind: 'block', type: 'cond_color_wait' },
          { kind: 'block', type: 'cond_color_ratio' },
          { kind: 'block', type: 'cond_color_dense' },
          { kind: 'block', type: 'cond_brightness' },
          { kind: 'block', type: 'cond_main_screen' },
          { kind: 'block', type: 'cond_loading' },
          { kind: 'block', type: 'cond_special_tag_exists' },
          { kind: 'block', type: 'cond_refresh_available' },
          { kind: 'block', type: 'cond_num_cmp' },
          { kind: 'block', type: 'cond_ocr_num_cmp' },
          { kind: 'block', type: 'cond_and' },
          { kind: 'block', type: 'cond_or' },
          { kind: 'block', type: 'cond_not' },
          { kind: 'block', type: 'cond_true' },
          { kind: 'block', type: 'cond_false' }
        ]
      },
      {
        kind: 'category', name: '定义', colour: String(PROC_COLOUR),
        contents: [
          { kind: 'block', type: 'proc_def' },
          { kind: 'block', type: 'proc_call' },
          { kind: 'block', type: 'v_param' },
          { kind: 'block', type: 'v_text' }
        ]
      }
    ]
  };

  // 修 Blockly 10.4.3 的多指触控死循环（上游 PR #8470）：
  // 两根手指拖积木时 handleTouchMove -> handleMove -> handleTouchMove 无限递归，报
  // "RangeError: Maximum call stack size exceeded"。
  if (Blockly.Gesture && Blockly.Gesture.prototype && Blockly.Touch &&
      typeof Blockly.Touch.getTouchIdentifierFromEvent === 'function') {
    Blockly.Gesture.prototype.handleTouchMove = function (e) {
      var pointerId = Blockly.Touch.getTouchIdentifierFromEvent(e);
      this.cachedPoints.set(pointerId, this.getTouchPoint(e));
      if (this.isPinchZoomEnabled && this.cachedPoints.size === 2) {
        this.handlePinch(e);
      } else {
        this.updateFromEvent(e);
        if (this.workspaceDragger) {
          this.workspaceDragger.drag(this.currentDragDeltaXY);
        } else if (this.blockDragger) {
          this.blockDragger.drag(this.mostRecentEvent, this.currentDragDeltaXY);
        } else if (this.bubbleDragger) {
          this.bubbleDragger.dragBubble(this.mostRecentEvent, this.currentDragDeltaXY);
        }
        e.preventDefault();
        e.stopPropagation();
      }
    };
  }

  // 渲染兜底（v3.70）：动态加字段后如果某字段还没 SVG 根，先重新初始化该积木再继续绘制。
  // 真机报错点：Drawer.layoutField_ 里 field.getSvgRoot() 为 null。
  (function () {
    try {
      var DrawerCtor = Blockly.blockRendering && Blockly.blockRendering.Drawer;
      var proto = DrawerCtor && DrawerCtor.prototype;
      if (!proto || typeof proto.layoutField_ !== 'function') return;
      var origLayoutField = proto.layoutField_;
      proto.layoutField_ = function (field) {
        try {
          var f = field && field.field;
          if (f && typeof f.getSvgRoot === 'function' && !f.getSvgRoot()) {
            var b = f.getSourceBlock ? f.getSourceBlock() : null;
            if (b && b.rendered && typeof b.initSvg === 'function') {
              b.initSvg();
              if (typeof b.queueRender === 'function') b.queueRender();
            }
          }
        } catch (err) {}
        return origLayoutField.call(this, field);
      };
    } catch (err) {}
  })();

  var workspace = Blockly.inject('blocklyDiv', {
    toolbox: toolbox,
    renderer: 'zelos',
    toolboxPosition: 'start',
    horizontalLayout: false,
    trashcan: false,
    sounds: false,
    media: 'media/',
    zoom: { controls: true, wheel: true, startScale: 0.85, maxScale: 1.5, minScale: 0.4 },
    grid: { spacing: 24, length: 3, colour: '#cfd8dc', snap: true },
    move: { scrollbars: true, drag: true, wheel: true }
  });

  var currentName = '';
  var canTest = false;
  var saveTimer = null;
  var lastSentJson = '';
  var loadingFlow = false;
  var dirty = false;

  function hideLoading() {
    var el = document.getElementById('loading');
    if (el) el.style.display = 'none';
  }

  function getFields(block) {
    var fields = {};
    block.inputList.forEach(function (input) {
      input.fieldRow.forEach(function (f) {
        if (f.name && f.name !== 'summary' && typeof f.getValue === 'function') {
          fields[f.name] = String(f.getValue());
        }
      });
    });
    return fields;
  }

  function blockToFlow(block) {
    var out = { id: block.id, type: block.type, fields: getFields(block) };
    if (block.isEnabled && !block.isEnabled()) out.disabled = true;
    if (typeof block.saveExtraState === 'function') {
      try {
        var extra = block.saveExtraState(true);
        if (extra !== null && extra !== undefined) out.extra = JSON.stringify(extra);
      } catch (e) {}
    }
    var doBlock = block.getInputTargetBlock('DO');
    if (doBlock) out.children = chainToFlow(doBlock);
    var elseBlock = block.getInputTargetBlock('ELSE');
    if (elseBlock) out.elseChildren = chainToFlow(elseBlock);
    var condBlock = block.getInputTargetBlock('COND');
    if (condBlock) out.cond = condToFlow(condBlock);
    block.inputList.forEach(function (inp) {
      if (!inp.name || inp.name === 'DO' || inp.name === 'ELSE' || inp.name === 'COND') return;
      var target = block.getInputTargetBlock(inp.name);
      if (target) {
        if (!out.inputs) out.inputs = {};
        out.inputs[inp.name] = condToFlow(target);
      }
    });
    return out;
  }

  function chainToFlow(block) {
    var list = [];
    var b = block;
    var guard = 0;
    while (b && guard < 2000) {
      list.push(blockToFlow(b));
      b = b.getNextBlock();
      guard++;
    }
    return list;
  }

  function condToFlow(block, depth) {
    depth = depth || 0;
    var out = { type: block.type, fields: getFields(block), args: [] };
    if (depth > 200) return out;
    var named = null;
    block.inputList.forEach(function (inp) {
      if (!inp.name) return;
      var target = block.getInputTargetBlock(inp.name);
      if (!target) return;
      if (inp.name === 'A' || inp.name === 'B') {
        out.args.push(condToFlow(target, depth + 1));
      } else {
        if (!named) named = {};
        named[inp.name] = condToFlow(target, depth + 1);
      }
    });
    if (named) out.inputs = named;
    return out;
  }

  function flowToBlockly(blocks) {
    var list = blocks || [];
    if (!list.length) return { blocks: { languageVersion: 0, blocks: [] } };
    return { blocks: { languageVersion: 0, blocks: [chainToBlockly(list)] } };
  }

  function flowToBlocklyBlock(b) {
    var out = { type: b.type, fields: {} };
    if (b.id) out.id = b.id;
    if (b.extra) {
      try { out.extraState = JSON.parse(b.extra); } catch (e) {}
    }
    if (b.fields) {
      for (var k in b.fields) out.fields[k] = String(b.fields[k]);
    }
    var inputs = {};
    if (b.children && b.children.length) inputs.DO = { block: chainToBlockly(b.children) };
    if (b.elseChildren && b.elseChildren.length) inputs.ELSE = { block: chainToBlockly(b.elseChildren) };
    if (b.cond) inputs.COND = { block: condToBlockly(b.cond) };
    if (b.inputs) {
      for (var n in b.inputs) {
        if (b.inputs[n] && !inputs[n]) inputs[n] = { block: condToBlockly(b.inputs[n]) };
      }
    }
    if (Object.keys(inputs).length) out.inputs = inputs;
    return out;
  }

  function chainToBlockly(list) {
    var head = flowToBlocklyBlock(list[0]);
    var cur = head;
    for (var i = 1; i < list.length; i++) {
      var next = flowToBlocklyBlock(list[i]);
      cur.next = { block: next };
      cur = next;
    }
    return head;
  }

  function condToBlockly(c) {
    var out = { type: c.type, fields: {} };
    if (c.fields) {
      for (var k in c.fields) out.fields[k] = String(c.fields[k]);
    }
    var names = ['A', 'B'];
    (c.args || []).forEach(function (arg, i) {
      if (i < 2) {
        if (!out.inputs) out.inputs = {};
        out.inputs[names[i]] = { block: condToBlockly(arg) };
      }
    });
    if (c.inputs) {
      for (var n in c.inputs) {
        if (c.inputs[n]) {
          if (!out.inputs) out.inputs = {};
          out.inputs[n] = { block: condToBlockly(c.inputs[n]) };
        }
      }
    }
    return out;
  }

  function knownBlock(type) {
    return !!(Blockly.Blocks && Blockly.Blocks[type]);
  }

  // 这些是带输出连接的值/条件积木，不能出现在语句链（顶层/children）里
  function isValueType(type) {
    return typeof type === 'string' && (
      type.indexOf('v_') === 0 ||
      type.indexOf('cond_') === 0 ||
      type === 'ac_number' ||
      type === 'ac_round'
    );
  }

  // 过滤掉已删除的旧积木（例如 v3.61~v3.64 的日常模块阶段积木）
  function sanitizeFields(type, fields) {
    var out = {};
    if (fields) {
      for (var k in fields) out[k] = fields[k];
    }
    // 旧版颜色积木的兜底字段名迁移到新字段
    if (type === 'ac_click_color') {
      if (out.fallback_x !== undefined) {
        if (out.fx === undefined) out.fx = out.fallback_x;
        delete out.fallback_x;
      }
      if (out.fallback_y !== undefined) {
        if (out.fy === undefined) out.fy = out.fallback_y;
        delete out.fallback_y;
      }
      if (out.on_missing === undefined && out.fx && out.fy) out.on_missing = 'fallback';
    }
    return out;
  }

  // ---- v3.68 旧字段 → 值积木输入 的自动迁移 ----

  function isBlank(v) {
    return v === undefined || v === null || String(v).trim() === '';
  }

  function makeCoord(x, y) {
    return { type: 'v_coord', fields: { x: String(x), y: String(y) } };
  }

  function makeArea(l, t, r, b) {
    return { type: 'v_area', fields: { l: String(l), t: String(t), r: String(r), b: String(b) } };
  }

  function makeAreaFromString(text) {
    var p = String(text === undefined || text === null ? '' : text).split(',').map(function (x) { return x.trim(); });
    if (p.length !== 4) return null;
    return makeArea(p[0], p[1], p[2], p[3]);
  }

  function makeColor(v) {
    return { type: 'v_color', fields: { color: RULE_HEX[v] || String(v) } };
  }

  function makeText(v) {
    return { type: 'v_text', fields: { text: String(v === undefined || v === null ? '' : v) } };
  }

  function takeCoord(fields, inputs, name, xKey, yKey) {
    if (!inputs[name] && fields[xKey] !== undefined && fields[yKey] !== undefined) {
      inputs[name] = makeCoord(fields[xKey], fields[yKey]);
    }
    delete fields[xKey];
    delete fields[yKey];
  }

  function takeArea(fields, inputs, name, key) {
    if (!inputs[name] && fields[key] !== undefined) {
      var a = makeAreaFromString(fields[key]);
      if (a) inputs[name] = a;
    }
    delete fields[key];
  }

  function takeColor(fields, inputs, name, key) {
    if (!inputs[name] && fields[key] !== undefined) {
      inputs[name] = makeColor(fields[key]);
    }
    delete fields[key];
  }

  function takeText(fields, inputs, name, key) {
    if (!inputs[name] && fields[key] !== undefined) {
      inputs[name] = makeText(fields[key]);
    }
    delete fields[key];
  }

  function migrateBlockFields(type, fields, inputs) {
    switch (type) {
      case 'ac_click':
      case 'ac_long_press':
      case 'ac_multi_click':
        takeCoord(fields, inputs, 'COORD', 'x', 'y');
        break;
      case 'ac_swipe':
      case 'ac_drag':
        takeCoord(fields, inputs, 'FROM', 'x', 'y');
        takeCoord(fields, inputs, 'TO', 'end_x', 'end_y');
        break;
      case 'ac_wait_pixel':
        takeCoord(fields, inputs, 'COORD', 'x', 'y');
        takeColor(fields, inputs, 'COLOR', 'color');
        break;
      case 'ac_wait_ocr':
        takeText(fields, inputs, 'TEXT', 'text');
        takeArea(fields, inputs, 'AREA', 'area');
        break;
      case 'ac_click_ocr':
        takeText(fields, inputs, 'TEXT', 'text');
        takeArea(fields, inputs, 'AREA', 'area');
        takeCoord(fields, inputs, 'FALLBACK', 'fx', 'fy');
        break;
      case 'ac_click_ocr_confirmed':
        takeText(fields, inputs, 'TEXT', 'text');
        takeArea(fields, inputs, 'AREA', 'area');
        takeCoord(fields, inputs, 'POINT', 'x', 'y');
        break;
      case 'ac_click_color':
        takeColor(fields, inputs, 'COLOR', 'rule');
        takeArea(fields, inputs, 'AREA', 'area');
        if (!inputs.EXCLUDE && !isBlank(fields.exclude)) {
          var ex = makeAreaFromString(fields.exclude);
          if (ex) inputs.EXCLUDE = ex;
        }
        delete fields.exclude;
        takeCoord(fields, inputs, 'FALLBACK', 'fx', 'fy');
        break;
      case 'ac_wait_color':
        takeColor(fields, inputs, 'COLOR', 'rule');
        takeArea(fields, inputs, 'AREA', 'area');
        break;
      case 'ac_click_ocr_or_color':
        takeText(fields, inputs, 'TEXT', 'text');
        takeArea(fields, inputs, 'OCR_AREA', 'ocr_area');
        takeColor(fields, inputs, 'COLOR', 'rule');
        takeArea(fields, inputs, 'COLOR_AREA', 'color_area');
        break;
      case 'cond_ocr_exists':
      case 'cond_ocr_wait':
      case 'cond_ocr_wait_any':
        takeText(fields, inputs, 'TEXT', 'text');
        takeArea(fields, inputs, 'AREA', 'area');
        break;
      case 'cond_color_exists':
      case 'cond_color_wait':
      case 'cond_color_ratio':
        takeColor(fields, inputs, 'COLOR', 'rule');
        takeArea(fields, inputs, 'AREA', 'area');
        break;
      case 'cond_color_dense':
        takeColor(fields, inputs, 'COLOR', 'rule');
        if (!inputs.EXCLUDE && !isBlank(fields.exclude)) {
          var ex2 = makeAreaFromString(fields.exclude);
          if (ex2) inputs.EXCLUDE = ex2;
        }
        delete fields.exclude;
        if (!inputs.AREA && !isBlank(fields.areas)) {
          var a2 = makeAreaFromString(fields.areas);
          if (a2) inputs.AREA = a2;
        }
        delete fields.areas;
        break;
      case 'cond_brightness':
        takeArea(fields, inputs, 'AREA', 'area');
        break;
      case 'cond_ocr_num_cmp':
        takeArea(fields, inputs, 'AREA_A', 'area_a');
        takeArea(fields, inputs, 'AREA_B', 'area_b');
        break;
      case 'v_color':
        if (fields.color === undefined && fields.value !== undefined) {
          fields.color = fields.value;
          delete fields.value;
        }
        break;
      default:
        break;
    }
  }

  function sanitizeBlocks(blocks) {
    if (!blocks || !blocks.length) return [];
    var out = [];
    blocks.forEach(function (b) {
      if (!b || !knownBlock(b.type)) return;
      // 用户拖到画布上但没接进插槽的值积木（典型的 v_area）会被当成步骤；
      // 语句链里不能有它，直接忽略，避免加载时报 missing previous connection
      if (isValueType(b.type)) return;
      var fields = sanitizeFields(b.type, b.fields || {});
      var inputs = {};
      if (b.inputs) {
        for (var k in b.inputs) inputs[k] = b.inputs[k];
      }
      migrateBlockFields(b.type, fields, inputs);
      var c = { id: b.id, type: b.type, fields: fields };
      if (b.disabled) c.disabled = true;
      if (b.extra) c.extra = String(b.extra);
      if (b.children) c.children = sanitizeBlocks(b.children);
      if (b.elseChildren) c.elseChildren = sanitizeBlocks(b.elseChildren);
      if (b.cond && knownBlock(b.cond.type)) c.cond = sanitizeCond(b.cond);
      var cleanInputs = {};
      for (var key in inputs) {
        var node = sanitizeCond(inputs[key]);
        if (node) cleanInputs[key] = node;
      }
      if (Object.keys(cleanInputs).length) c.inputs = cleanInputs;
      out.push(c);
    });
    return out;
  }

  function sanitizeCond(c) {
    if (!c || !knownBlock(c.type)) return null;
    var fields = {};
    if (c.fields) {
      for (var k in c.fields) fields[k] = c.fields[k];
    }
    var inputs = {};
    if (c.inputs) {
      for (var k2 in c.inputs) inputs[k2] = c.inputs[k2];
    }

    // 旧流程：颜色密集条件可能带多个区域（分号分隔），迁移成多个单区域条件的 或
    if (c.type === 'cond_color_dense' && fields.areas !== undefined) {
      var segs = String(fields.areas).split(';').map(function (x) { return x.trim(); }).filter(function (x) { return x.length > 0; });
      var colorNode = inputs.COLOR || (fields.rule !== undefined ? makeColor(fields.rule) : null);
      var exclNode = inputs.EXCLUDE || (!isBlank(fields.exclude) ? makeAreaFromString(fields.exclude) : null);
      delete fields.areas;
      delete fields.rule;
      delete fields.exclude;
      if (segs.length > 1) {
        var parts = [];
        segs.forEach(function (seg) {
          var area = makeAreaFromString(seg);
          if (!area) return;
          var nd = { type: 'cond_color_dense', fields: {}, inputs: {} };
          for (var fk in fields) nd.fields[fk] = fields[fk];
          if (colorNode) nd.inputs.COLOR = colorNode;
          if (exclNode) nd.inputs.EXCLUDE = exclNode;
          nd.inputs.AREA = area;
          var s2 = sanitizeCond(nd);
          if (s2) parts.push(s2);
        });
        if (!parts.length) return null;
        if (parts.length === 1) return parts[0];
        // Blockly 的 或 只有两个输入：多个时嵌套成二叉树
        var node = parts[parts.length - 1];
        for (var pi = parts.length - 2; pi >= 0; pi--) {
          node = { type: 'cond_or', fields: {}, args: [parts[pi], node] };
        }
        return node;
      } else if (segs.length === 1) {
        var only = makeAreaFromString(segs[0]);
        if (only) inputs.AREA = only;
        if (colorNode) inputs.COLOR = colorNode;
        if (exclNode) inputs.EXCLUDE = exclNode;
      }
    } else {
      migrateBlockFields(c.type, fields, inputs);
    }

    var out = { type: c.type, fields: fields };
    if (c.args) {
      out.args = c.args.map(function (a) { return sanitizeCond(a); }).filter(function (x) { return !!x; });
    }
    var cleanInputs = {};
    for (var key in inputs) {
      var node = sanitizeCond(inputs[key]);
      if (node) cleanInputs[key] = node;
    }
    if (Object.keys(cleanInputs).length) out.inputs = cleanInputs;
    return out;
  }

  function statusError(err) {
    var el = document.getElementById('status');
    if (el) el.textContent = 'JS 错误: ' + (err && err.message ? err.message : String(err));
  }

  function normalizeFlowList(blocks) {
    var out = [];
    var startId = '';
    (blocks || []).forEach(function (b) {
      if (!b) return;
      if (b.type === 'flow_start') {
        if (!startId && b.id) startId = b.id;
        (b.children || []).forEach(function (c) {
          if (c && c.type !== 'flow_start' && c.type !== 'proc_def' && !isValueType(c.type)) out.push(c);
        });
        return;
      }
      if (b.type === 'proc_def' || isValueType(b.type)) return;
      out.push(b);
    });
    if (!startId) startId = makeBlockId('start');
    out.unshift({ id: startId, type: 'flow_start', fields: {} });
    return out;
  }

  function flowBlockSpecToProcedure(spec) {
    var extra = {};
    if (spec && spec.extra) {
      try { extra = JSON.parse(spec.extra); } catch (e) {}
    }
    return {
      id: (extra && extra.id) || makeBlockId('p'),
      name: (spec && spec.fields && spec.fields.name) ? String(spec.fields.name) : '未命名积木',
      params: normalizeParams(extra && extra.params ? extra.params : []),
      blocks: (spec && spec.children) ? spec.children : []
    };
  }

  function mergeProcedures(globalList, inlineList) {
    var map = {}, order = [];
    (globalList || []).concat(inlineList || []).forEach(function (p) {
      if (!p || !p.id) return;
      if (!map[p.id]) order.push(p.id);
      map[p.id] = p;
    });
    var out = [];
    order.forEach(function (id) {
      var p = map[id];
      out.push({
        id: p.id,
        name: p.name || '未命名积木',
        params: normalizeParams(p.params || []),
        blocks: sanitizeBlocks(p.blocks || [])
      });
    });
    return out;
  }

  function workspaceProcedures() {
    var list = [];
    workspace.getTopBlocks(true).forEach(function (b) {
      if (b.type !== 'proc_def') return;
      var extra = {};
      try { extra = b.saveExtraState ? b.saveExtraState(true) : {}; } catch (e) {}
      var name = '';
      try { name = String(b.getFieldValue('name') || '').trim(); } catch (e) {}
      if (!name) name = '未命名积木';
      var body = b.getInputTargetBlock('DO');
      list.push({
        id: (extra && extra.id) || b.procId_ || makeBlockId('p'),
        name: name,
        params: normalizeParams(extra && extra.params ? extra.params : b.procParams_),
        blocks: body ? chainToFlow(body) : []
      });
    });
    // id 不重复
    var seen = {};
    list.forEach(function (p) {
      var base = p.id, n = 2;
      while (seen[p.id]) { p.id = base + '_' + n; n++; }
      seen[p.id] = true;
    });
    return list;
  }

  function getFlowJsonSafe() {
    try {
      return JSON.stringify(workspaceToFlow());
    } catch (err) {
      statusError(err);
      return null;
    }
  }

  function getProceduresJsonSafe() {
    try {
      return JSON.stringify(workspaceProcedures());
    } catch (err) {
      statusError(err);
      return null;
    }
  }

  function workspaceToFlow() {
    var result = [];
    workspace.getTopBlocks(true).forEach(function (b) {
      if (b.type === 'proc_def') return;
      // 漂浮在画布上的值积木不参与流程链（它应该接在某个插槽里）
      if (b.outputConnection || isValueType(b.type)) return;
      result = result.concat(chainToFlow(b));
    });
    return normalizeFlowList(result);
  }

  function notifyChanged() {
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(function () {
      try {
        var json = getFlowJsonSafe();
        if (json === null) return;
        var procs = getProceduresJsonSafe();
        if (procs === null) return;
        var key = json + '\n' + procs;
        if (key !== lastSentJson && window.Android && window.Android.onFlowChanged) {
          lastSentJson = key;
          window.Android.onFlowChanged(json, document.getElementById('flowName').value, procs);
        }
      } catch (err) {
        statusError(err);
      }
    }, 800);
  }

  // ===================== 底部属性条 =====================

  var FIELD_LABELS = {
    text: '文字', area: '区域', ocr_area: '文字区域', color_area: '颜色区域',
    areas: '区域列表', exclude: '排除区域', desc: '界面', features: '界面特征',
    rule: '颜色', timeout: '超时', interval: '间隔', ms: '等待', duration: '时长',
    count: '次数', times: '重复次数', tolerance: '容差', retry_ms: '重试等待',
    value: '值', min: '最小占比', color: '颜色值', on_missing: '找不到时',
    op: '比较', module: '模块', mode_a: '取值A', mode_b: '取值B',
    area_a: '区域A', area_b: '区域B', x: 'X', y: 'Y', fx: '兜底X', fy: '兜底Y',
    l: '左', t: '上', r: '右', b: '下', color: '颜色',
    end_x: '终点X', end_y: '终点Y', name: '参数名', proc: '定义积木'
  };
  var NUM_FIELDS = ['duration', 'ms', 'timeout', 'interval', 'count', 'times', 'tolerance', 'retry_ms', 'value', 'min'];
  var AREA_FIELDS = ['area', 'ocr_area', 'color_area', 'exclude'];
  var FIELD_UNITS = {
    ms: '毫秒', duration: '毫秒', timeout: '毫秒', interval: '毫秒', retry_ms: '毫秒',
    count: '次', times: '次'
  };

  var currentBlock = null;
  var readers = [];

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }

  function makePill(value, wide) {
    var inp = document.createElement('input');
    inp.type = 'text';
    inp.setAttribute('inputmode', 'decimal');
    inp.className = 'pw-pill' + (wide ? ' wide' : '');
    inp.value = (value === undefined || value === null) ? '' : String(value);
    return inp;
  }

  function hidePropPanel() {
    var bar = document.getElementById('propbar');
    if (bar) bar.style.display = 'none';
    var wrap = document.getElementById('propFields');
    if (wrap) wrap.innerHTML = '';
    var apply = document.getElementById('btnApply');
    if (apply) apply.style.display = '';
    readers = [];
    currentBlock = null;
  }

  function showProcDefPanel(block) {
    var wrap = document.getElementById('propFields');
    var apply = document.getElementById('btnApply');
    if (apply) apply.style.display = 'none';
    document.getElementById('propTitle').textContent = '定义积木（全局共享）';
    wrap.appendChild(el('span', 'pw-label', '所有方案和模块都能调用'));
    var btn = el('button', 'pw-btn', '编辑定义（名称 / 参数）');
    btn.addEventListener('click', function () { openProcModal(block); });
    wrap.appendChild(btn);
    document.getElementById('propbar').style.display = 'flex';
  }

  function showPropPanel(block) {
    if (!block || (block.isDisposed && block.isDisposed())) return;
    if (!block.workspace || block.workspace !== workspace) { hidePropPanel(); return; }
    var bar = document.getElementById('propbar');
    if (currentBlock === block && bar.style.display === 'flex') return;

    var wrap = document.getElementById('propFields');
    wrap.innerHTML = '';
    readers = [];
    currentBlock = block;
    var apply = document.getElementById('btnApply');
    if (apply) apply.style.display = '';

    if (block.type === 'proc_def') { showProcDefPanel(block); return; }

    var fields = [];
    block.inputList.forEach(function (inp) {
      inp.fieldRow.forEach(function (f) { if (f.name) fields.push(f); });
    });
    var byName = {};
    fields.forEach(function (f) { byName[f.name] = f; });
    var used = {};
    document.getElementById('propTitle').textContent = '参数：' + (BLOCK_TITLES[block.type] || block.type);

    function addUnit(parent, text) {
      if (text) parent.appendChild(el('span', 'pw-unit', text));
    }

    function addPair(fa, fb, la, lb) {
      var w = el('span', 'pw');
      w.appendChild(el('span', 'pw-label', la));
      var ia = makePill(fa.getValue());
      w.appendChild(ia);
      addUnit(w, '%');
      w.appendChild(el('span', 'pw-label', lb));
      var ib = makePill(fb.getValue());
      w.appendChild(ib);
      addUnit(w, '%');
      wrap.appendChild(w);
      readers.push(function () {
        return [[fa.name, ia.value.trim()], [fb.name, ib.value.trim()]];
      });
    }

    function addRegionWidget(f) {
      var raw = String(f.getValue() || '').trim();
      var nums = raw ? raw.split(',').map(function (s) { return s.trim(); }) : ['', '', '', ''];
      var w = el('span', 'pw');
      w.appendChild(el('span', 'pw-label', FIELD_LABELS[f.name] || '区域'));
      var box = el('span', 'pw-coord');
      var inputs = [];
      ['左', '上', '右', '下'].forEach(function (lbl, i) {
        box.appendChild(el('span', 'pw-label', lbl));
        var inp = makePill(i < nums.length ? nums[i] : '');
        box.appendChild(inp);
        inputs.push(inp);
      });
      w.appendChild(box);
      wrap.appendChild(w);
      readers.push(function () {
        var vals = inputs.map(function (i) { return i.value.trim(); });
        return [[f.name, vals.join('') === '' ? '' : vals.join(',')]];
      });
    }

    function addAreasWidget(f) {
      var rows = String(f.getValue() || '').split(';').map(function (x) { return x.trim(); }).filter(function (x) { return x.length > 0; });
      if (!rows.length) rows = [''];
      var w = el('span', 'pw');
      w.appendChild(el('span', 'pw-label', FIELD_LABELS[f.name] || '区域'));
      var box = el('span', 'pw-areas');
      var inputs = [];
      rows.forEach(function (row) {
        var r = el('div', 'pw-areas-row');
        var nums = row.split(',');
        ['左', '上', '右', '下'].forEach(function (lbl, i) {
          r.appendChild(el('span', 'pw-label', lbl));
          var inp = makePill(i < nums.length ? nums[i].trim() : '');
          r.appendChild(inp);
          inputs.push(inp);
        });
        box.appendChild(r);
      });
      w.appendChild(box);
      wrap.appendChild(w);
      readers.push(function () {
        var out = [];
        for (var i = 0; i < inputs.length; i += 4) {
          var vals = [inputs[i].value.trim(), inputs[i + 1].value.trim(), inputs[i + 2].value.trim(), inputs[i + 3].value.trim()];
          if (vals.join('') !== '') out.push(vals.join(','));
        }
        return [[f.name, out.join(';')]];
      });
    }

    function addAreaFieldsWidget(fl, ft, fr, fb) {
      var w = el('span', 'pw');
      w.appendChild(el('span', 'pw-label', '区域'));
      var box = el('span', 'pw-coord');
      var inputs = [];
      [fl, ft, fr, fb].forEach(function (ff, i) {
        box.appendChild(el('span', 'pw-label', ['左', '上', '右', '下'][i]));
        var inp = makePill(ff.getValue());
        box.appendChild(inp);
        inputs.push(inp);
      });
      w.appendChild(box);
      wrap.appendChild(w);
      readers.push(function () {
        return [
          [fl.name, inputs[0].value.trim()],
          [ft.name, inputs[1].value.trim()],
          [fr.name, inputs[2].value.trim()],
          [fb.name, inputs[3].value.trim()]
        ];
      });
    }

    fields.forEach(function (f) {
      if (!f.name || used[f.name]) return;
      if (f.name === 'l' && byName.t && byName.r && byName.b) {
        addAreaFieldsWidget(f, byName.t, byName.r, byName.b);
        used.l = true; used.t = true; used.r = true; used.b = true;
        return;
      }
      if (f instanceof Blockly.FieldDropdown) {
        var w = el('span', 'pw');
        w.appendChild(el('span', 'pw-label', FIELD_LABELS[f.name] || f.name));
        var sel = document.createElement('select');
        sel.className = 'pw-select';
        var opts = f.getOptions(false);
        opts.forEach(function (op) {
          var o = document.createElement('option');
          o.value = op[1];
          o.textContent = op[0];
          sel.appendChild(o);
        });
        sel.value = String(f.getValue());
        w.appendChild(sel);
        wrap.appendChild(w);
        readers.push((function (field, select) {
          return function () { return [[field.name, select.value]]; };
        })(f, sel));
        used[f.name] = true;
        return;
      }
      // 坐标成对字段
      var partner = null;
      if (f.name === 'x' && byName.y) partner = 'y';
      else if (f.name === 'fx' && byName.fy) partner = 'fy';
      else if (f.name === 'end_x' && byName.end_y) partner = 'end_y';
      if (partner) {
        addPair(f, byName[partner],
          f.name === 'fx' ? '兜底X' : (f.name === 'end_x' ? '终点X' : 'X'),
          partner === 'fy' ? '兜底Y' : (partner === 'end_y' ? '终点Y' : 'Y'));
        used[f.name] = true;
        used[partner] = true;
        return;
      }
      if (AREA_FIELDS.indexOf(f.name) >= 0) { addRegionWidget(f); used[f.name] = true; return; }
      if (f.name === 'areas') { addAreasWidget(f); used[f.name] = true; return; }
      if (NUM_FIELDS.indexOf(f.name) >= 0) {
        var nw = el('span', 'pw');
        nw.appendChild(el('span', 'pw-label', FIELD_LABELS[f.name] || f.name));
        var inp = makePill(f.getValue());
        nw.appendChild(inp);
        addUnit(nw, FIELD_UNITS[f.name] || '');
        wrap.appendChild(nw);
        readers.push((function (field, input) {
          return function () { return [[field.name, input.value.trim()]]; };
        })(f, inp));
        used[f.name] = true;
        return;
      }
      var tw = el('span', 'pw');
      tw.appendChild(el('span', 'pw-label', FIELD_LABELS[f.name] || f.name));
      var tinp = makePill(f.getValue(), true);
      tw.appendChild(tinp);
      wrap.appendChild(tw);
      readers.push((function (field, input) {
        return function () { return [[field.name, input.value.trim()]]; };
      })(f, tinp));
      used[f.name] = true;
    });

    if (!fields.length) {
      hidePropPanel();
      return;
    }
    bar.style.display = 'flex';
  }

  document.getElementById('btnApply').addEventListener('click', function () {
    var block = currentBlock;
    if (!block || (block.isDisposed && block.isDisposed())) { hidePropPanel(); return; }
    try {
      readers.forEach(function (read) {
        read().forEach(function (pair) {
          var field = block.getField(pair[0]);
          if (field) block.setFieldValue(pair[1], pair[0]);
        });
      });
      try { block.unselect(); } catch (e) {}
      hidePropPanel();
    } catch (err) {
      statusError(err);
    }
  });

  document.getElementById('btnCloseProp').addEventListener('click', function () {
    var block = currentBlock;
    if (block) { try { block.unselect(); } catch (e) {} }
    hidePropPanel();
  });

  // 让积木里的输入框不再调起 Blockly 自己的内联编辑器（手机上点不开），
  // 点字段直接选中积木，在底部属性条里编辑。下拉框保留自己的菜单。
  if (Blockly.Field && Blockly.Field.prototype && Blockly.Field.prototype.showEditor_) {
    Blockly.Field.prototype.showEditor_ = function () {
      try {
        var b = this.getSourceBlock ? this.getSourceBlock() : null;
        if (b && b.workspace === workspace) {
          b.select();
          if (b.type === 'proc_def') openProcModal(b);
          else showPropPanel(b);
        }
      } catch (err) { statusError(err); }
    };
  }

  // ===================== 图片对比回传 =====================

  var compareResult = null;

  function fmtNum(n) {
    var v = Number(n);
    if (!isFinite(v)) return '';
    return String(Math.round(v * 10) / 10);
  }

  function hideChooser() {
    document.getElementById('chooser').style.display = 'none';
    compareResult = null;
  }

  function toRgbHex(v) {
    var h = String(v || '').trim();
    if (/^#[0-9a-fA-F]{8}$/.test(h)) h = '#' + h.substring(3);
    if (/^[0-9a-fA-F]{8}$/.test(h)) h = '#' + h.substring(2);
    if (h.charAt(0) !== '#') h = '#' + h;
    return h;
  }

  function pointChoices(p) {
    var x = fmtNum(p.x), y = fmtNum(p.y);
    var color = toRgbHex(p.color || '#FFFFFF');
    return [
      {
        label: '只插入：坐标', type: 'v_coord',
        fields: function () { return { x: x, y: y }; }
      },
      {
        label: '只插入：颜色值', type: 'v_color',
        fields: function () { return { color: color }; }
      }
    ];
  }

  function regionChoices(r) {
    var l = fmtNum(r.l), t = fmtNum(r.t), rr = fmtNum(r.r), b = fmtNum(r.b);
    return [
      {
        label: '只插入：区域坐标', type: 'v_area',
        fields: function () { return { l: l, t: t, r: rr, b: b }; }
      }
    ];
  }

  function showChooser(result) {
    compareResult = result;
    var box = document.getElementById('chooserBox');
    box.innerHTML = '';
    var title = el('div', '', '');
    title.id = 'chooserTitle';
    title.textContent = result.kind === 'point'
      ? ('点坐标 ' + fmtNum(result.x) + '%, ' + fmtNum(result.y) + '%   颜色 ' + (result.color || ''))
      : ('区域 左' + fmtNum(result.l) + '% 上' + fmtNum(result.t) + '% 右' + fmtNum(result.r) + '% 下' + fmtNum(result.b) + '%');
    box.appendChild(title);
    var choices = result.kind === 'point' ? pointChoices(result) : regionChoices(result);
    choices.forEach(function (choice) {
      var btn = el('button', 'choiceBtn', choice.label);
      btn.addEventListener('click', function () {
        hideChooser();
        insertBlockAtBlank(choice.type, choice.fields ? choice.fields() : {}, choice.inputs ? choice.inputs() : null);
      });
      box.appendChild(btn);
    });
    var cancel = el('button', 'choiceBtn', '取消');
    cancel.id = 'chooserCancel';
    cancel.addEventListener('click', hideChooser);
    box.appendChild(cancel);
    document.getElementById('chooser').style.display = 'flex';
  }

  function insertBlockAtBlank(type, fields, inputs) {
    try {
      var spec = { type: type, fields: fields || {} };
      if (inputs && Object.keys(inputs).length) spec.inputs = inputs;
      var state = flowToBlocklyBlock(spec);
      var n = workspace.getTopBlocks(false).length;
      var m = workspace.getMetrics ? workspace.getMetrics() : null;
      var left = (m && isFinite(m.viewLeft)) ? m.viewLeft : (workspace.scrollX || 0);
      var top = (m && isFinite(m.viewTop)) ? m.viewTop : (workspace.scrollY || 0);
      var before = {};
      workspace.getTopBlocks(false).forEach(function (b) { before[b.id] = true; });
      Blockly.serialization.blocks.append(state, workspace);
      var block = null;
      var tops = workspace.getTopBlocks(false);
      for (var i = 0; i < tops.length; i++) {
        if (!before[tops[i].id]) { block = tops[i]; break; }
      }
      if (block) {
        block.moveBy(left + 60 + (n % 4) * 36, top + 60 + (n % 4) * 36);
        try { block.select(); } catch (e) {}
        try { if (workspace.centerOnBlock) workspace.centerOnBlock(block.id); } catch (e) {}
        dirty = true;
        notifyChanged();
        showPropPanel(block);
      }
    } catch (err) {
      statusError(err);
    }
  }

  // ===================== 全局定义编辑弹窗 =====================

  var procModalBlock = null;
  var procModalDraft = { name: '', params: [] };

  function openProcModal(block) {
    if (!block || block.type !== 'proc_def') return;
    procModalBlock = block;
    var params = normalizeParams(block.procParams_ || []);
    procModalDraft = {
      name: String(block.getFieldValue('name') || ''),
      params: params.map(function (p) { return { name: p.name, type: p.type }; })
    };
    document.getElementById('procName').value = procModalDraft.name;
    renderProcModalRows();
    document.getElementById('procModal').style.display = 'flex';
  }

  function closeProcModal() {
    document.getElementById('procModal').style.display = 'none';
    procModalBlock = null;
    procModalDraft = { name: '', params: [] };
  }

  function renderProcModalRows() {
    var wrap = document.getElementById('procRows');
    wrap.innerHTML = '';
    procModalDraft.params.forEach(function (p, idx) {
      var row = el('div', 'pm-row');
      row.appendChild(el('span', 'pm-label', '参数 ' + (idx + 1)));
      var nameInp = document.createElement('input');
      nameInp.type = 'text';
      nameInp.className = 'pm-input pm-row-name';
      nameInp.value = p.name;
      nameInp.addEventListener('input', function () { procModalDraft.params[idx].name = nameInp.value; });
      row.appendChild(nameInp);
      var sel = document.createElement('select');
      sel.className = 'pm-select';
      PROC_TYPE_OPTIONS.forEach(function (op) {
        var o = document.createElement('option');
        o.value = op[1];
        o.textContent = op[0];
        sel.appendChild(o);
      });
      sel.value = p.type;
      sel.addEventListener('change', function () { procModalDraft.params[idx].type = sel.value; });
      row.appendChild(sel);
      var del = el('button', 'pm-del', '删除');
      del.addEventListener('click', function () {
        procModalDraft.params.splice(idx, 1);
        renderProcModalRows();
      });
      row.appendChild(del);
      wrap.appendChild(row);
    });
  }

  document.getElementById('procAdd').addEventListener('click', function () {
    procModalDraft.params.push({ name: '参数' + (procModalDraft.params.length + 1), type: 'number' });
    renderProcModalRows();
  });
  document.getElementById('procCancel').addEventListener('click', closeProcModal);
  document.getElementById('procModal').addEventListener('click', function (e) {
    if (e.target === this) closeProcModal();
  });
  document.getElementById('procOk').addEventListener('click', function () {
    var block = procModalBlock;
    var name = document.getElementById('procName').value.trim() || '未命名积木';
    var params = normalizeParams(procModalDraft.params);
    closeProcModal();
    if (!block || (block.isDisposed && block.isDisposed())) return;
    try {
      block.procParams_ = params;
      block.setFieldValue(name, 'name');
      block.refreshProcSummary_();
      refreshProcCatalog();
      dirty = true;
      notifyChanged();
    } catch (err) { statusError(err); }
  });

  // ===================== 事件 =====================

  workspace.addChangeListener(function (e) {
    if (loadingFlow || procRefreshing) return;
    try {
      if (e && e.type === 'create' && e.blockId) {
        var created = workspace.getBlockById(e.blockId);
        if (created) addDefaultTextBlock(created);
      }
      if (e && (e.type === 'selected' || e.type === 'click')) {
        if (e.type === 'click') {
          var clicked = e.blockId ? workspace.getBlockById(e.blockId) : null;
          if (clicked) showPropPanel(clicked);
          return;
        }
        var id = e.newElementId;
        var blk = id ? workspace.getBlockById(id) : null;
        if (blk) showPropPanel(blk); else hidePropPanel();
        return;
      }
      if (e && e.isUiEvent) return;
      if (currentBlock && currentBlock.isDisposed && currentBlock.isDisposed()) hidePropPanel();
      dirty = true;
      notifyChanged();
      scheduleProcRefresh();
    } catch (err) {
      statusError(err);
    }
  });

  function updateCount() {
    if (loadingFlow || procRefreshing) return;
    var n = workspace.getAllBlocks(false).length;
    document.getElementById('status').textContent = n + ' 块积木';
  }
  workspace.addChangeListener(function (e) {
    if (loadingFlow) return;
    if (e && e.isUiEvent) return;
    try { updateCount(); } catch (err) { statusError(err); }
  });

  // ===================== 对外 API =====================

  function layoutProcedureBlocks() {
    var defs = [];
    var mainRoot = null;
    workspace.getTopBlocks(true).forEach(function (b) {
      if (b.type === 'proc_def') defs.push(b);
      else if (!mainRoot) mainRoot = b;
    });
    if (!defs.length) return;
    var baseX = 80, baseY = 80, mainW = 600;
    if (mainRoot) {
      var pos = mainRoot.getRelativeToSurfaceXY();
      baseX = pos.x; baseY = pos.y;
      try {
        var hw = mainRoot.getHeightWidth();
        if (hw && hw.width) mainW = hw.width;
      } catch (e) {}
    }
    var x = baseX + Math.max(900, mainW + 200);
    defs.forEach(function (b, i) {
      var p = b.getRelativeToSurfaceXY();
      b.moveBy(x + i * 880 - p.x, baseY - p.y);
    });
  }

  window.editor = {
    loadFlow: function (blocksJson, name, testable, proceduresJson) {
      var loading = document.getElementById('loading');
      if (loading) loading.style.display = 'flex';
      hidePropPanel();
      try {
        var rawBlocks = typeof blocksJson === 'string' ? JSON.parse(blocksJson) : blocksJson;
        var blocks = sanitizeBlocks(rawBlocks || []);
        var inlineProcs = [];
        var flowBlocks = [];
        blocks.forEach(function (b) {
          if (b && b.type === 'proc_def') inlineProcs.push(flowBlockSpecToProcedure(b));
          else flowBlocks.push(b);
        });
        var globalProcs = [];
        if (proceduresJson) {
          try {
            var pj = typeof proceduresJson === 'string' ? JSON.parse(proceduresJson) : proceduresJson;
            if (Array.isArray(pj)) globalProcs = pj;
          } catch (e) {}
        }
        var procs = mergeProcedures(globalProcs, inlineProcs);
        flowBlocks = normalizeFlowList(flowBlocks);
        currentName = name || '';
        canTest = true;
        loadingFlow = true;
        Blockly.Events.disable();
        try {
          workspace.clear();
          var stateBlocks = [];
          procs.forEach(function (p, idx) {
            var spec = {
              id: 'pdef_' + p.id,
              type: 'proc_def',
              fields: { name: p.name || '未命名积木' },
              extra: JSON.stringify({ id: p.id, params: p.params || [] }),
              children: p.blocks || []
            };
            var st = flowToBlocklyBlock(spec);
            st.x = 1600;
            st.y = 120 + idx * 280;
            stateBlocks.push(st);
          });
          var mainState = chainToBlockly(flowBlocks);
          mainState.x = 80;
          mainState.y = 80;
          stateBlocks.push(mainState);
          Blockly.serialization.workspaces.load(
            { blocks: { languageVersion: 0, blocks: stateBlocks } }, workspace
          );
          workspace.clearUndo();
          layoutProcedureBlocks();
          var root = null;
          workspace.getTopBlocks(true).forEach(function (b) {
            if (!root && b.type !== 'proc_def') root = b;
          });
          try {
            if (root && workspace.centerOnBlock) workspace.centerOnBlock(root.id);
            else workspace.scrollCenter();
          } catch (e) {}
        } finally {
          Blockly.Events.enable();
          loadingFlow = false;
          dirty = false;
        }
        document.getElementById('flowName').value = currentName;
        document.getElementById('btnTest').style.display = 'inline-block';
        workspace.getAllBlocks(false).forEach(addDefaultTextBlock);
        var n = workspace.getAllBlocks(false).length;
        document.getElementById('status').textContent = n + ' 块积木';
        refreshProcCatalog();
        lastSentJson = '';
      } catch (err) {
        statusError(err);
      } finally {
        hideLoading();
      }
    },
    getDirtyState: function () {
      if (!dirty) return '';
      try {
        return JSON.stringify({ blocks: workspaceToFlow(), procedures: workspaceProcedures() });
      } catch (err) {
        statusError(err);
        return '';
      }
    },
    getFlowJson: getFlowJsonSafe,
    getProceduresJson: getProceduresJsonSafe,
    getDirtyJson: function () { return dirty ? (getFlowJsonSafe() || '') : ''; },
    onImageCompareResult: function (json) {
      try {
        var r = typeof json === 'string' ? JSON.parse(json) : json;
        if (r && r.kind) showChooser(r);
      } catch (err) {
        statusError(err);
      }
    },
    insertBlockAtBlank: insertBlockAtBlank
  };

  document.getElementById('btnImageCompare').addEventListener('click', function () {
    if (window.Android && window.Android.openImageCompare) window.Android.openImageCompare();
  });

  document.getElementById('btnSave').addEventListener('click', function () {
    var name = document.getElementById('flowName').value.trim();
    if (!name) {
      document.getElementById('status').textContent = '请填写方案名称';
      return;
    }
    var json = getFlowJsonSafe();
    var procs = getProceduresJsonSafe();
    if (json === null || procs === null) return;
    if (window.Android && window.Android.onSave) {
      window.Android.onSave(name, json, procs);
      dirty = false;
      lastSentJson = json + '\n' + procs;
    }
  });

  document.getElementById('btnTest').addEventListener('click', function () {
    var name = document.getElementById('flowName').value.trim();
    var json = getFlowJsonSafe();
    var procs = getProceduresJsonSafe();
    if (json === null || procs === null) return;
    if (window.Android && window.Android.onTestRun) {
      // 只试跑不保存：dirty/草稿保持原样
      window.Android.onTestRun(name, json, procs);
    }
  });

  document.getElementById('btnClose').addEventListener('click', function () {
    var json = dirty ? (getFlowJsonSafe() || '') : '';
    var procs = dirty ? (getProceduresJsonSafe() || '') : '';
    if (window.Android && window.Android.onClose) {
      window.Android.onClose(json, document.getElementById('flowName').value.trim(), procs);
    }
  });

  window.addEventListener('resize', function () {
    Blockly.svgResize(workspace);
  });

  window.addEventListener('error', function (e) {
    var el2 = document.getElementById('status');
    if (!el2) return;
    var loc = '';
    if (e && e.filename) {
      var slash = e.filename.lastIndexOf('/');
      loc = ' @' + e.filename.substring(slash + 1) + ':' + e.lineno + ':' + e.colno;
    }
    el2.textContent = 'JS 错误: ' + (e && e.message ? e.message : '未知') + loc;
  });

  if (window.Android && window.Android.onEditorReady) {
    window.Android.onEditorReady();
  }
})();
