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

  function condToFlow(block, depth) {
    depth = depth || 0;
    var out = { type: block.type, fields: getFields(block), args: [] };
    if (depth > 200) return out;
    ['A', 'B'].forEach(function (name) {
      var target = block.getInputTargetBlock(name);
      if (target) out.args.push(condToFlow(target, depth + 1));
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

  function statusError(err) {
    var el = document.getElementById('status');
    if (el) el.textContent = 'JS 错误: ' + (err && err.message ? err.message : String(err));
  }

  function getFlowJsonSafe() {
    try {
      return JSON.stringify(workspaceToFlow());
    } catch (err) {
      statusError(err);
      return null;
    }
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
      try {
        var json = getFlowJsonSafe();
        if (json === null) return;
        if (json !== lastSentJson && window.Android && window.Android.onFlowChanged) {
          lastSentJson = json;
          window.Android.onFlowChanged(json, document.getElementById('flowName').value);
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
    end_x: '终点X', end_y: '终点Y'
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
    readers = [];
    currentBlock = null;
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

    fields.forEach(function (f) {
      if (!f.name || used[f.name]) return;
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
      wrap.appendChild(el('span', 'pw-label', '这个积木没有可填的参数'));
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
          showPropPanel(b);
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

  function pointChoices(p) {
    var x = fmtNum(p.x), y = fmtNum(p.y);
    var color = p.color || '#FFFFFFFF';
    return [
      { label: '点击 x,y', type: 'ac_click', fields: function () { return { x: x, y: y }; } },
      { label: '长按 x,y', type: 'ac_long_press', fields: function () { return { x: x, y: y, duration: '500' }; } },
      { label: '等待像素颜色', type: 'ac_wait_pixel', fields: function () { return { color: color, x: x, y: y, tolerance: '30', timeout: '30000' }; } }
    ];
  }

  function regionChoices(r) {
    var area = fmtNum(r.l) + ',' + fmtNum(r.t) + ',' + fmtNum(r.r) + ',' + fmtNum(r.b);
    return [
      { label: '点击文字（区域）', type: 'ac_click_ocr', fields: function () { return { text: '', area: area, timeout: '30000', interval: '500', on_missing: 'skip', fx: '', fy: '' }; } },
      { label: '等待文字（区域）', type: 'ac_wait_ocr', fields: function () { return { text: '', area: area, timeout: '30000', interval: '500' }; } },
      { label: '确认界面（区域）', type: 'ac_ensure_screen', fields: function () { return { desc: '', features: '|' + area, timeout: '30000' }; } },
      { label: '颜色搜索点击（区域）', type: 'ac_click_color', fields: function () { return { rule: '确认按钮白', area: area, timeout: '0', interval: '300', min: '', exclude: '', on_missing: 'skip', fx: '', fy: '' }; } }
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
        insertBlockAtBlank(choice.type, choice.fields());
      });
      box.appendChild(btn);
    });
    var cancel = el('button', 'choiceBtn', '取消');
    cancel.id = 'chooserCancel';
    cancel.addEventListener('click', hideChooser);
    box.appendChild(cancel);
    document.getElementById('chooser').style.display = 'flex';
  }

  function insertBlockAtBlank(type, fields) {
    try {
      var block = workspace.newBlock(type);
      block.initSvg();
      block.render();
      if (fields) {
        for (var k in fields) {
          if (block.getField(k)) {
            try { block.setFieldValue(String(fields[k]), k); } catch (e) {}
          }
        }
      }
      var n = workspace.getTopBlocks(false).length;
      var m = workspace.getMetrics ? workspace.getMetrics() : null;
      var left = (m && isFinite(m.viewLeft)) ? m.viewLeft : (workspace.scrollX || 0);
      var top = (m && isFinite(m.viewTop)) ? m.viewTop : (workspace.scrollY || 0);
      block.moveBy(left + 60 + (n % 4) * 36, top + 60 + (n % 4) * 36);
      try { block.select(); } catch (e) {}
      try { if (workspace.centerOnBlock) workspace.centerOnBlock(block.id); } catch (e) {}
      dirty = true;
      notifyChanged();
      showPropPanel(block);
    } catch (err) {
      statusError(err);
    }
  }

  // ===================== 事件 =====================

  workspace.addChangeListener(function (e) {
    if (loadingFlow) return;
    try {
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
    } catch (err) {
      statusError(err);
    }
  });

  function updateCount() {
    if (loadingFlow) return;
    var n = workspace.getAllBlocks(false).length;
    document.getElementById('status').textContent = n + ' 块积木';
  }
  workspace.addChangeListener(function (e) {
    if (loadingFlow) return;
    if (e && e.isUiEvent) return;
    try { updateCount(); } catch (err) { statusError(err); }
  });

  // ===================== 对外 API =====================

  window.editor = {
    loadFlow: function (blocksJson, name, testable) {
      var loading = document.getElementById('loading');
      if (loading) loading.style.display = 'flex';
      hidePropPanel();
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
        statusError(err);
      } finally {
        hideLoading();
      }
    },
    getFlowJson: getFlowJsonSafe,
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
    if (json === null) return;
    if (window.Android && window.Android.onSave) {
      window.Android.onSave(name, json);
      dirty = false;
      lastSentJson = json;
    }
  });

  document.getElementById('btnTest').addEventListener('click', function () {
    var name = document.getElementById('flowName').value.trim();
    if (!name) {
      document.getElementById('status').textContent = '请填写方案名称';
      return;
    }
    var json = getFlowJsonSafe();
    if (json === null) return;
    if (window.Android && window.Android.onTestRun) {
      window.Android.onTestRun(name, json);
      dirty = false;
      lastSentJson = json;
    }
  });

  document.getElementById('btnClose').addEventListener('click', function () {
    var json = dirty ? (getFlowJsonSafe() || '') : '';
    if (window.Android && window.Android.onClose) {
      window.Android.onClose(json, document.getElementById('flowName').value.trim());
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
