/* autocracker 积木编辑器（v3.65）
 * 使用离线 Blockly；积木 type 与 Kotlin 端 FlowTypes 一致。
 * 与 Android 通信：
 *   window.Android.onEditorReady()
 *   window.Android.onSave(name, flowJson)
 *   window.Android.onTestRun(name, flowJson)
 *   window.Android.onClose(json, name)   // json 为空表示没改动
 *   window.Android.onFlowChanged(json, name)  // 真正编辑时的草稿
 * 由 Android 调用：
 *   editor.loadFlow(blocksJson, name, canTest)
 *   editor.getFlowJson()
 *   editor.getDirtyJson()
 */
(function () {
  'use strict';

  function fieldInput(name, text) {
    return { type: 'field_input', name: name, text: text || '' };
  }

  function dropdown(name, options) {
    return { type: 'field_dropdown', name: name, options: options };
  }

  function simple(type, label, args, colour) {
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
    return {
      type: type,
      message0: label,
      args0: args,
      colour: colour || 160,
      output: 'Boolean',
      tooltip: ''
    };
  }

  var RULE_OPTIONS = [
    ['START黄字', 'START黄字'],
    ['开始唤醒灰', '开始唤醒灰'],
    ['今日配给黄', '今日配给黄'],
    ['弹窗X灰圆', '弹窗X灰圆'],
    ['确认按钮白', '确认按钮白'],
    ['蓝底铃铛', '蓝底铃铛'],
    ['橙色收取', '橙色收取'],
    ['已收灰', '已收灰'],
    ['访问下位橙', '访问下位橙'],
    ['公招空槽蓝', '公招空槽蓝'],
    ['公招确认蓝', '公招确认蓝'],
    ['购买物品橙', '购买物品橙'],
    ['任务收集蓝', '任务收集蓝'],
    ['NEW红', 'NEW红'],
    ['快捷置入橙', '快捷置入橙']
  ];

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

  var defs = [
    // ============ 动作 ============
    simple('ac_click', '点击 x:%1 y:%2', [
      fieldInput('x', '50'), fieldInput('y', '50')
    ], ACTION),
    simple('ac_long_press', '长按 x:%1 y:%2 %3 毫秒', [
      fieldInput('x', '50'), fieldInput('y', '50'), fieldInput('duration', '500')
    ], ACTION),
    simple('ac_wait', '等待 %1 毫秒', [
      fieldInput('ms', '1000')
    ], ACTION),
    simple('ac_swipe', '滑动 (%1,%2) → (%3,%4) %5 毫秒', [
      fieldInput('x', '50'), fieldInput('y', '50'),
      fieldInput('end_x', '50'), fieldInput('end_y', '30'), fieldInput('duration', '300')
    ], ACTION),
    simple('ac_drag', '长按拖动 (%1,%2) → (%3,%4) %5 毫秒', [
      fieldInput('x', '50'), fieldInput('y', '50'),
      fieldInput('end_x', '50'), fieldInput('end_y', '30'), fieldInput('duration', '500')
    ], ACTION),
    simple('ac_multi_click', '连点 x:%1 y:%2 %3 次 间隔 %4 毫秒', [
      fieldInput('x', '50'), fieldInput('y', '50'),
      fieldInput('count', '2'), fieldInput('interval', '300')
    ], ACTION),
    simple('ac_wait_pixel', '等待颜色 %1 在 (%2,%3) 容差 %4 最多 %5 毫秒', [
      fieldInput('color', '#FFFFFFFF'),
      fieldInput('x', '50'), fieldInput('y', '50'),
      fieldInput('tolerance', '30'), fieldInput('timeout', '30000')
    ], RECOG),
    simple('ac_press_back', '按返回键', [], ACTION),
    simple('ac_log', '日志：%1', [
      fieldInput('text', '说明文字')
    ], ACTION),

    // ============ 识别 / 等待 ============
    simple('ac_wait_ocr', '等待文字「%1」区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      fieldInput('text', '基建'), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ], RECOG),
    simple('ac_click_ocr', '点击文字「%1」区域 %2 最多 %3 毫秒 每 %4 毫秒；找不到 %5 坐标 %6,%7', [
      fieldInput('text', '基建'), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500'),
      dropdown('on_missing', ON_MISSING), fieldInput('fx', ''), fieldInput('fy', '')
    ], RECOG),
    simple('ac_click_ocr_confirmed', '确认文字「%1」区域 %2 后点击 (%3,%4) 最多 %5 毫秒', [
      fieldInput('text', '首页'), fieldInput('area', '0,0,100,100'),
      fieldInput('x', '10'), fieldInput('y', '4'), fieldInput('timeout', '5000')
    ], RECOG),
    simple('ac_click_color', '颜色搜索点击 %1 区域 %2 最多 %3 毫秒 每 %4 毫秒（密度≥%5 排除 %6）；找不到 %7 坐标 %8,%9', [
      dropdown('rule', RULE_OPTIONS), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '0'), fieldInput('interval', '300'),
      fieldInput('min', ''), fieldInput('exclude', ''),
      dropdown('on_missing', ON_MISSING), fieldInput('fx', ''), fieldInput('fy', '')
    ], RECOG),
    simple('ac_wait_color', '等待颜色 %1 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      dropdown('rule', RULE_OPTIONS), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ], RECOG),
    simple('ac_click_ocr_or_color', '点文字「%1」区域 %2 最多 %3 毫秒；否则点颜色 %4 区域 %5（等 %6 毫秒再试）；都没有 %7', [
      fieldInput('text', '访问下位'), fieldInput('ocr_area', '75,74,100,96'),
      fieldInput('timeout', '10000'), dropdown('rule', RULE_OPTIONS),
      fieldInput('color_area', '85,88,97,97'), fieldInput('retry_ms', '0'),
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
    condition('cond_ocr_exists', '识别到文字「%1」区域 %2', [
      fieldInput('text', '基建'), fieldInput('area', '0,0,100,100')
    ]),
    condition('cond_ocr_wait', '等到文字「%1」区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      fieldInput('text', '基建'), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ]),
    condition('cond_ocr_wait_any', '等到文字之一「%1」（|分隔）区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      fieldInput('text', '获得物资|获得信用'), fieldInput('area', '20,10,80,40'),
      fieldInput('timeout', '3000'), fieldInput('interval', '300')
    ]),
    condition('cond_color_exists', '识别到颜色 %1 区域 %2', [
      dropdown('rule', RULE_OPTIONS), fieldInput('area', '0,0,100,100')
    ]),
    condition('cond_color_wait', '等到颜色 %1 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      dropdown('rule', RULE_OPTIONS), fieldInput('area', '0,0,100,100'),
      fieldInput('timeout', '30000'), fieldInput('interval', '500')
    ]),
    condition('cond_color_ratio', '颜色 %1 区域 %2 占比超过 %3', [
      dropdown('rule', RULE_OPTIONS), fieldInput('area', '0,0,100,100'),
      fieldInput('min', '0.2')
    ]),
    condition('cond_color_dense', '颜色 %1 在区域 %2（多个用;分隔）密集出现 密度≥%3 排除 %4', [
      dropdown('rule', RULE_OPTIONS), fieldInput('areas', '0,0,100,100'),
      fieldInput('min', '0.08'), fieldInput('exclude', '')
    ]),
    condition('cond_brightness', '区域 %1 平均亮度 %2 %3', [
      fieldInput('area', '0,0,100,100'),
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
      message0: 'OCR数字（%1 区域 %2）%3 OCR数字（%4 区域 %5）', args0: [
        dropdown('mode_a', [['第一个数字', 'first'], ['卡片价（最右块）', 'card']]),
        fieldInput('area_a', '90,2,98,8.5'),
        dropdown('op', [['>', 'gt'], ['≥', 'ge'], ['<', 'lt'], ['≤', 'le']]),
        dropdown('mode_b', [['第一个数字', 'first'], ['卡片价（最右块）', 'card']]),
        fieldInput('area_b', '90,2,98,8.5')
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

  Blockly.defineBlocksWithJsonArray(defs);

  var toolbox = {
    kind: 'categoryToolbox',
    contents: [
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
          { kind: 'block', type: 'cond_false' },
          { kind: 'block', type: 'ac_number' },
          { kind: 'block', type: 'ac_round' }
        ]
      }
    ]
  };

  var workspace = Blockly.inject('blocklyDiv', {
    toolbox: toolbox,
    renderer: 'zelos',
    toolboxPosition: 'start',
    horizontalLayout: false,
    trashcan: true,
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
        if (f.name && typeof f.getValue === 'function') {
          fields[f.name] = String(f.getValue());
        }
      });
    });
    return fields;
  }

  function blockToFlow(block) {
    var out = { id: block.id, type: block.type, fields: getFields(block) };
    if (block.isEnabled && !block.isEnabled()) out.disabled = true;
    var doBlock = block.getInputTargetBlock('DO');
    if (doBlock) out.children = chainToFlow(doBlock);
    var elseBlock = block.getInputTargetBlock('ELSE');
    if (elseBlock) out.elseChildren = chainToFlow(elseBlock);
    var condBlock = block.getInputTargetBlock('COND');
    if (condBlock) out.cond = condToFlow(condBlock);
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

  function condToFlow(block) {
    var out = { type: block.type, fields: getFields(block), args: [] };
    ['A', 'B'].forEach(function (name) {
      var target = block.getInputTargetBlock(name);
      if (target) out.args.push(condToFlow(target));
    });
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
    if (b.fields) {
      for (var k in b.fields) out.fields[k] = String(b.fields[k]);
    }
    var inputs = {};
    if (b.children && b.children.length) inputs.DO = { block: chainToBlockly(b.children) };
    if (b.elseChildren && b.elseChildren.length) inputs.ELSE = { block: chainToBlockly(b.elseChildren) };
    if (b.cond) inputs.COND = { block: condToBlockly(b.cond) };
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
    return out;
  }

  function knownBlock(type) {
    return !!(Blockly.Blocks && Blockly.Blocks[type]);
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

  function sanitizeBlocks(blocks) {
    if (!blocks || !blocks.length) return [];
    var out = [];
    blocks.forEach(function (b) {
      if (!b || !knownBlock(b.type)) return;
      var c = { id: b.id, type: b.type, fields: sanitizeFields(b.type, b.fields) };
      if (b.disabled) c.disabled = true;
      if (b.children) c.children = sanitizeBlocks(b.children);
      if (b.elseChildren) c.elseChildren = sanitizeBlocks(b.elseChildren);
      if (b.cond && knownBlock(b.cond.type)) c.cond = sanitizeCond(b.cond);
      out.push(c);
    });
    return out;
  }

  function sanitizeCond(c) {
    if (!c || !knownBlock(c.type)) return null;
    var out = { type: c.type, fields: c.fields || {} };
    if (c.args) {
      out.args = c.args.map(sanitizeCond).filter(function (x) { return !!x; });
    }
    return out;
  }

  function getFlowJson() {
    return JSON.stringify(workspaceToFlow());
  }

  function workspaceToFlow() {
    var result = [];
    workspace.getTopBlocks(true).forEach(function (b) {
      result = result.concat(chainToFlow(b));
    });
    return result;
  }

  function notifyChanged() {
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(function () {
      var json = getFlowJson();
      if (json !== lastSentJson && window.Android && window.Android.onFlowChanged) {
        lastSentJson = json;
        window.Android.onFlowChanged(json, document.getElementById('flowName').value);
      }
    }, 800);
  }

  workspace.addChangeListener(function (e) {
    if (loadingFlow) return;
    if (e && e.isUiEvent) return;
    dirty = true;
    notifyChanged();
  });

  window.editor = {
    loadFlow: function (blocksJson, name, testable) {
      var loading = document.getElementById('loading');
      if (loading) loading.style.display = 'flex';
      try {
        var blocks = typeof blocksJson === 'string' ? JSON.parse(blocksJson) : blocksJson;
        blocks = sanitizeBlocks(blocks);
        currentName = name || '';
        canTest = !!testable;
        loadingFlow = true;
        Blockly.Events.disable();
        try {
          workspace.clear();
          Blockly.serialization.workspaces.load(flowToBlockly(blocks), workspace);
          workspace.clearUndo();
          try { workspace.scrollCenter(); } catch (e) {}
        } finally {
          Blockly.Events.enable();
          loadingFlow = false;
          dirty = false;
        }
        document.getElementById('flowName').value = currentName;
        document.getElementById('btnTest').style.display = canTest ? 'inline-block' : 'none';
        var n = workspace.getAllBlocks(false).length;
        document.getElementById('status').textContent = n + ' 块积木';
      } catch (err) {
        document.getElementById('status').textContent = '加载失败: ' + err.message;
      } finally {
        hideLoading();
      }
    },
    getFlowJson: getFlowJson,
    getDirtyJson: function () { return dirty ? getFlowJson() : ''; }
  };

  function updateCount() {
    if (loadingFlow) return;
    var n = workspace.getAllBlocks(false).length;
    document.getElementById('status').textContent = n + ' 块积木';
  }
  workspace.addChangeListener(updateCount);

  document.getElementById('btnSave').addEventListener('click', function () {
    var name = document.getElementById('flowName').value.trim();
    if (!name) {
      document.getElementById('status').textContent = '请填写方案名称';
      return;
    }
    if (window.Android && window.Android.onSave) {
      window.Android.onSave(name, getFlowJson());
      dirty = false;
      lastSentJson = getFlowJson();
    }
  });

  document.getElementById('btnTest').addEventListener('click', function () {
    var name = document.getElementById('flowName').value.trim();
    if (!name) {
      document.getElementById('status').textContent = '请填写方案名称';
      return;
    }
    if (window.Android && window.Android.onTestRun) {
      window.Android.onTestRun(name, getFlowJson());
      dirty = false;
      lastSentJson = getFlowJson();
    }
  });

  document.getElementById('btnClose').addEventListener('click', function () {
    if (window.Android && window.Android.onClose) {
      window.Android.onClose(dirty ? getFlowJson() : '', document.getElementById('flowName').value.trim());
    }
  });

  window.addEventListener('resize', function () {
    Blockly.svgResize(workspace);
  });

  window.addEventListener('error', function (e) {
    var el = document.getElementById('status');
    if (el) el.textContent = 'JS 错误: ' + (e && e.message ? e.message : '未知');
  });

  if (window.Android && window.Android.onEditorReady) {
    window.Android.onEditorReady();
  }
})();
