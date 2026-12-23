/* autocracker 积木编辑器（v3.61）
 * 使用离线 Blockly；积木 type 与 Kotlin 端 FlowTypes 一致。
 * 与 Android 通信：
 *   window.Android.onEditorReady()
 *   window.Android.onSave(name, flowJson)
 *   window.Android.onTestRun(name, flowJson)
 *   window.Android.onClose()
 * 由 Android 调用：
 *   editor.loadFlow(blocksJson, name, canTest)
 *   editor.getFlowJson()
 */
(function () {
  'use strict';

  function simple(type, label, fields, colour, opts) {
    var args = fields.map(function (f) {
      if (f.options) {
        return { type: 'field_dropdown', name: f.name, options: f.options };
      }
      return { type: 'field_input', name: f.name, text: f.text || '' };
    });
    var def = {
      type: type,
      message0: label,
      args0: args,
      colour: colour,
      previousStatement: null,
      nextStatement: null,
      tooltip: ''
    };
    if (opts) {
      for (var k in opts) def[k] = opts[k];
    }
    return def;
  }

  function condition(type, label, fields, colour) {
    var args = (fields || []).map(function (f) {
      if (f.options) {
        return { type: 'field_dropdown', name: f.name, options: f.options };
      }
      return { type: 'field_input', name: f.name, text: f.text || '' };
    });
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
    ['任务收集蓝', '任务收集蓝']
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

  var ACTION_COLOUR = 210;
  var RECOG_COLOUR = 160;
  var CTRL_COLOUR = 45;
  var MODULE_COLOUR = 280;

  var defs = [
    // ---------- 动作 ----------
    simple('ac_click', '点击 x:%1 y:%2', [
      { name: 'x', text: '50' }, { name: 'y', text: '50' }
    ], ACTION_COLOUR),
    simple('ac_long_press', '长按 x:%1 y:%2 %3 毫秒', [
      { name: 'x', text: '50' }, { name: 'y', text: '50' }, { name: 'duration', text: '500' }
    ], ACTION_COLOUR),
    simple('ac_wait', '等待 %1 毫秒', [
      { name: 'ms', text: '1000' }
    ], ACTION_COLOUR),
    simple('ac_swipe', '滑动 (%1,%2) → (%3,%4) %5 毫秒', [
      { name: 'x', text: '50' }, { name: 'y', text: '50' },
      { name: 'end_x', text: '50' }, { name: 'end_y', text: '30' },
      { name: 'duration', text: '300' }
    ], ACTION_COLOUR),
    simple('ac_drag', '长按拖动 (%1,%2) → (%3,%4) %5 毫秒', [
      { name: 'x', text: '50' }, { name: 'y', text: '50' },
      { name: 'end_x', text: '50' }, { name: 'end_y', text: '30' },
      { name: 'duration', text: '500' }
    ], ACTION_COLOUR),
    simple('ac_multi_click', '连点 x:%1 y:%2 %3 次 间隔 %4 毫秒', [
      { name: 'x', text: '50' }, { name: 'y', text: '50' },
      { name: 'count', text: '2' }, { name: 'interval', text: '300' }
    ], ACTION_COLOUR),
    simple('ac_wait_pixel', '等待颜色 %1 在 (%2,%3) 容差 %4 最多 %5 毫秒', [
      { name: 'color', text: '#FFFFFFFF' },
      { name: 'x', text: '50' }, { name: 'y', text: '50' },
      { name: 'tolerance', text: '30' }, { name: 'timeout', text: '30000' }
    ], RECOG_COLOUR),
    simple('ac_press_back', '按返回键', [], ACTION_COLOUR),
    simple('ac_log', '日志：%1', [
      { name: 'text', text: '说明文字' }
    ], ACTION_COLOUR),

    // ---------- 识别 / 等待 ----------
    simple('ac_wait_ocr', '等待文字「%1」 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      { name: 'text', text: '基建' }, { name: 'area', text: '0,0,100,100' },
      { name: 'timeout', text: '30000' }, { name: 'interval', text: '500' }
    ], RECOG_COLOUR),
    simple('ac_click_ocr', '点击文字「%1」 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      { name: 'text', text: '基建' }, { name: 'area', text: '0,0,100,100' },
      { name: 'timeout', text: '30000' }, { name: 'interval', text: '500' }
    ], RECOG_COLOUR),
    simple('ac_click_ocr_confirmed', '确认文字「%1」 区域 %2 后点击 (%3,%4) 最多 %5 毫秒', [
      { name: 'text', text: '首页' }, { name: 'area', text: '0,0,100,100' },
      { name: 'x', text: '10' }, { name: 'y', text: '4' },
      { name: 'timeout', text: '5000' }
    ], RECOG_COLOUR),
    simple('ac_click_color', '颜色搜索点击 %1 区域 %2 兜底 (%3,%4)', [
      { name: 'rule', options: RULE_OPTIONS },
      { name: 'area', text: '0,0,100,100' },
      { name: 'fallback_x', text: '' }, { name: 'fallback_y', text: '' }
    ], RECOG_COLOUR),
    simple('ac_wait_color', '等待颜色 %1 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      { name: 'rule', options: RULE_OPTIONS },
      { name: 'area', text: '0,0,100,100' },
      { name: 'timeout', text: '30000' }, { name: 'interval', text: '500' }
    ], RECOG_COLOUR),
    simple('ac_wait_loading', '等游戏加载完，最多 %1 毫秒', [
      { name: 'timeout', text: '90000' }
    ], RECOG_COLOUR),
    simple('ac_wait_battle_end', '等「行动结束」，最多 %1 毫秒', [
      { name: 'timeout', text: '120000' }
    ], RECOG_COLOUR),
    simple('ac_wait_main_screen', '等主界面，最多 %1 毫秒', [
      { name: 'timeout', text: '4000' }
    ], RECOG_COLOUR),
    simple('ac_ensure_screen', '确认界面「%1」 特征 %2 最多 %3 毫秒', [
      { name: 'desc', text: '主界面' }, { name: 'features', text: '任务|55,74,68,93;基建|71,78,82,95' },
      { name: 'timeout', text: '30000' }
    ], RECOG_COLOUR),

    // ---------- 控制 ----------
    {
      type: 'ac_if', message0: '如果 %1', args0: [
        { type: 'input_value', name: 'COND', check: 'Boolean' }
      ], message1: '那么 %1', args1: [
        { type: 'input_statement', name: 'DO' }
      ], message2: '否则 %1', args2: [
        { type: 'input_statement', name: 'ELSE' }
      ], colour: CTRL_COLOUR, previousStatement: null, nextStatement: null
    },
    {
      type: 'ac_while', message0: '当 %1 成立时重复执行 %2', args0: [
        { type: 'input_value', name: 'COND', check: 'Boolean' },
        { type: 'input_statement', name: 'DO' }
      ], colour: CTRL_COLOUR, previousStatement: null, nextStatement: null
    },
    {
      type: 'ac_repeat', message0: '重复 %1 次', args0: [
        { type: 'field_input', name: 'times', text: '3' }
      ], message1: '执行 %1', args1: [
        { type: 'input_statement', name: 'DO' }
      ], colour: CTRL_COLOUR, previousStatement: null, nextStatement: null
    },
    simple('ac_break', '跳出循环', [], CTRL_COLOUR),
    simple('ac_stop', '停止流程', [], CTRL_COLOUR),
    simple('ac_call_module', '执行模块 %1', [
      { name: 'module', options: MODULE_OPTIONS }
    ], MODULE_COLOUR),

    // ---------- 条件 ----------
    condition('cond_ocr_exists', '识别到文字「%1」 区域 %2', [
      { name: 'text', text: '基建' }, { name: 'area', text: '0,0,100,100' }
    ]),
    condition('cond_ocr_wait', '等到文字「%1」 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      { name: 'text', text: '基建' }, { name: 'area', text: '0,0,100,100' },
      { name: 'timeout', text: '30000' }, { name: 'interval', text: '500' }
    ]),
    condition('cond_color_exists', '识别到颜色 %1 区域 %2', [
      { name: 'rule', options: RULE_OPTIONS }, { name: 'area', text: '0,0,100,100' }
    ]),
    condition('cond_color_wait', '等到颜色 %1 区域 %2 最多 %3 毫秒 每 %4 毫秒检测', [
      { name: 'rule', options: RULE_OPTIONS }, { name: 'area', text: '0,0,100,100' },
      { name: 'timeout', text: '30000' }, { name: 'interval', text: '500' }
    ]),
    condition('cond_color_ratio', '颜色 %1 区域 %2 占比超过 %3', [
      { name: 'rule', options: RULE_OPTIONS }, { name: 'area', text: '0,0,100,100' },
      { name: 'min', text: '0.2' }
    ]),
    condition('cond_brightness', '区域 %1 平均亮度 %2 %3', [
      { name: 'area', text: '0,0,100,100' },
      { name: 'op', options: [['大于', '>'], ['小于', '<']] },
      { name: 'value', text: '170' }
    ]),
    condition('cond_main_screen', '当前在主界面', []),
    condition('cond_loading', '当前是加载画面', []),
    {
      type: 'cond_and', message0: '%1 且 %2', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' },
        { type: 'input_value', name: 'B', check: 'Boolean' }
      ], colour: 160, output: 'Boolean'
    },
    {
      type: 'cond_or', message0: '%1 或 %2', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' },
        { type: 'input_value', name: 'B', check: 'Boolean' }
      ], colour: 160, output: 'Boolean'
    },
    {
      type: 'cond_not', message0: '不是 %1', args0: [
        { type: 'input_value', name: 'A', check: 'Boolean' }
      ], colour: 160, output: 'Boolean'
    },
    condition('cond_true', '真', []),
    condition('cond_false', '假', []),

    // ---------- 日常模块步骤 ----------
    simple('ac_enter_base', '进基建（识别文字，兜底坐标）', [], MODULE_COLOUR),
    simple('ac_clear_popups_daily_ration', '领取「今日配给」', [], MODULE_COLOUR),
    simple('ac_clear_popups_loop', '清弹窗循环（找 X / 进基建）', [], MODULE_COLOUR),
    simple('ac_base_bell', '点蓝底铃铛展开底栏', [], MODULE_COLOUR),
    simple('ac_base_bar_items', '底栏按名字逐个收取', [], MODULE_COLOUR),
    simple('ac_base_meeting_room', '点「会客室」', [], MODULE_COLOUR),
    simple('ac_clue_click_collect', '点「收集中」', [], MODULE_COLOUR),
    simple('ac_clue_open_board', '打开线索面板', [], MODULE_COLOUR),
    simple('ac_clue_top_receive', '线索上面按钮领取 NEW', [], MODULE_COLOUR),
    simple('ac_clue_mid_take', '线索中间按钮全部收取', [], MODULE_COLOUR),
    simple('ac_clue_quick_insert', '快捷置入（橙色才点）', [], MODULE_COLOUR),
    simple('ac_clue_unlock', '解锁线索（亮才点）', [], MODULE_COLOUR),
    simple('ac_clue_confirm_room', '确认回到会客室', [], MODULE_COLOUR),
    simple('ac_friend_entry', '点「好友」', [], MODULE_COLOUR),
    simple('ac_friend_list', '点「好友列表」', [], MODULE_COLOUR),
    simple('ac_friend_row1', '点第一行倒数第二个按钮', [], MODULE_COLOUR),
    simple('ac_friend_visits', '循环访问下位', [], MODULE_COLOUR),
    simple('ac_friend_finish_nav', '好友访问收尾（小房子→公开招募）', [], MODULE_COLOUR),
    simple('ac_recruit_wait_screen', '确认公招列表界面', [], MODULE_COLOUR),
    simple('ac_recruit_collect', '领取 4 个已完成招募', [], MODULE_COLOUR),
    simple('ac_recruit_open_slots', '开 4 个空位招募', [], MODULE_COLOUR),
    simple('ac_credit_enter', '进入信用交易所', [], MODULE_COLOUR),
    simple('ac_credit_collect', '收取信用', [], MODULE_COLOUR),
    simple('ac_credit_buy_top', '上排 5 格从右到左买', [], MODULE_COLOUR),
    simple('ac_credit_buy_bottom', '下排 5 格从左到右买', [], MODULE_COLOUR),
    simple('ac_dismiss_obtain_popup', '点掉「获得物资」弹窗，最多 %1 毫秒', [
      { name: 'timeout', text: '3000' }
    ], MODULE_COLOUR),
    simple('ac_mission_enter', '进入任务页', [], MODULE_COLOUR),
    simple('ac_mission_collect_daily', '日常任务收集全部', [], MODULE_COLOUR),
    simple('ac_mission_weekly_tab', '切到周常任务', [], MODULE_COLOUR),
    simple('ac_mission_collect_weekly', '周常任务收集全部', [], MODULE_COLOUR),
    simple('ac_enter_game_start', '等 START 并点击', [], MODULE_COLOUR),
    simple('ac_enter_game_wake', '等「开始唤醒」并点击', [], MODULE_COLOUR),
    simple('ac_battle_nav_to_1_7', '导航到 1-7 关卡详情', [], MODULE_COLOUR),
    simple('ac_battle_enter', '开始行动并进入编队', [], MODULE_COLOUR),
    simple('ac_battle_wait_end', '等战斗结束', [], MODULE_COLOUR),
    simple('ac_battle_return_home', '战后继续并返回主界面', [], MODULE_COLOUR)
  ];

  Blockly.defineBlocksWithJsonArray(defs);

  var toolbox = {
    kind: 'categoryToolbox',
    contents: [
      {
        kind: 'category', name: '动作', colour: String(ACTION_COLOUR),
        contents: [
          { kind: 'block', type: 'ac_click' },
          { kind: 'block', type: 'ac_long_press' },
          { kind: 'block', type: 'ac_wait' },
          { kind: 'block', type: 'ac_swipe' },
          { kind: 'block', type: 'ac_drag' },
          { kind: 'block', type: 'ac_multi_click' },
          { kind: 'block', type: 'ac_press_back' },
          { kind: 'block', type: 'ac_log' }
        ]
      },
      {
        kind: 'category', name: '识别', colour: String(RECOG_COLOUR),
        contents: [
          { kind: 'block', type: 'ac_wait_ocr' },
          { kind: 'block', type: 'ac_click_ocr' },
          { kind: 'block', type: 'ac_click_ocr_confirmed' },
          { kind: 'block', type: 'ac_click_color' },
          { kind: 'block', type: 'ac_wait_color' },
          { kind: 'block', type: 'ac_wait_pixel' },
          { kind: 'block', type: 'ac_wait_loading' },
          { kind: 'block', type: 'ac_wait_main_screen' },
          { kind: 'block', type: 'ac_wait_battle_end' },
          { kind: 'block', type: 'ac_ensure_screen' }
        ]
      },
      {
        kind: 'category', name: '控制', colour: String(CTRL_COLOUR),
        contents: [
          { kind: 'block', type: 'ac_if' },
          { kind: 'block', type: 'ac_while' },
          { kind: 'block', type: 'ac_repeat' },
          { kind: 'block', type: 'ac_break' },
          { kind: 'block', type: 'ac_stop' },
          { kind: 'block', type: 'ac_call_module' }
        ]
      },
      {
        kind: 'category', name: '条件', colour: '160',
        contents: [
          { kind: 'block', type: 'cond_ocr_exists' },
          { kind: 'block', type: 'cond_ocr_wait' },
          { kind: 'block', type: 'cond_color_exists' },
          { kind: 'block', type: 'cond_color_wait' },
          { kind: 'block', type: 'cond_color_ratio' },
          { kind: 'block', type: 'cond_brightness' },
          { kind: 'block', type: 'cond_main_screen' },
          { kind: 'block', type: 'cond_loading' },
          { kind: 'block', type: 'cond_and' },
          { kind: 'block', type: 'cond_or' },
          { kind: 'block', type: 'cond_not' },
          { kind: 'block', type: 'cond_true' },
          { kind: 'block', type: 'cond_false' }
        ]
      },
      {
        kind: 'category', name: '日常模块', colour: String(MODULE_COLOUR),
        contents: [
          { kind: 'block', type: 'ac_call_module' },
          { kind: 'block', type: 'ac_enter_game_start' },
          { kind: 'block', type: 'ac_enter_game_wake' },
          { kind: 'block', type: 'ac_enter_base' },
          { kind: 'block', type: 'ac_clear_popups_daily_ration' },
          { kind: 'block', type: 'ac_clear_popups_loop' },
          { kind: 'block', type: 'ac_base_bell' },
          { kind: 'block', type: 'ac_base_bar_items' },
          { kind: 'block', type: 'ac_base_meeting_room' },
          { kind: 'block', type: 'ac_clue_click_collect' },
          { kind: 'block', type: 'ac_clue_open_board' },
          { kind: 'block', type: 'ac_clue_top_receive' },
          { kind: 'block', type: 'ac_clue_mid_take' },
          { kind: 'block', type: 'ac_clue_quick_insert' },
          { kind: 'block', type: 'ac_clue_unlock' },
          { kind: 'block', type: 'ac_clue_confirm_room' },
          { kind: 'block', type: 'ac_friend_entry' },
          { kind: 'block', type: 'ac_friend_list' },
          { kind: 'block', type: 'ac_friend_row1' },
          { kind: 'block', type: 'ac_friend_visits' },
          { kind: 'block', type: 'ac_friend_finish_nav' },
          { kind: 'block', type: 'ac_recruit_wait_screen' },
          { kind: 'block', type: 'ac_recruit_collect' },
          { kind: 'block', type: 'ac_recruit_open_slots' },
          { kind: 'block', type: 'ac_credit_enter' },
          { kind: 'block', type: 'ac_credit_collect' },
          { kind: 'block', type: 'ac_credit_buy_top' },
          { kind: 'block', type: 'ac_credit_buy_bottom' },
          { kind: 'block', type: 'ac_dismiss_obtain_popup' },
          { kind: 'block', type: 'ac_mission_enter' },
          { kind: 'block', type: 'ac_mission_collect_daily' },
          { kind: 'block', type: 'ac_mission_weekly_tab' },
          { kind: 'block', type: 'ac_mission_collect_weekly' },
          { kind: 'block', type: 'ac_battle_nav_to_1_7' },
          { kind: 'block', type: 'ac_battle_enter' },
          { kind: 'block', type: 'ac_battle_wait_end' },
          { kind: 'block', type: 'ac_battle_return_home' }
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
    zoom: { controls: true, wheel: true, startScale: 0.85, maxScale: 1.5, minScale: 0.4 },
    grid: { spacing: 24, length: 3, colour: '#cfd8dc', snap: true },
    move: { scrollbars: true, drag: true, wheel: true }
  });

  var currentName = '';
  var canTest = false;
  var saveTimer = null;
  var lastSentJson = '';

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
    while (b && guard < 1000) {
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

  // 只有真正的编辑才置 dirty；加载流程期间的 change 事件全部忽略，
  // 避免「点开看一眼就返回」被误判成修改并自动保存。
  var loadingFlow = false;
  var dirty = false;

  workspace.addChangeListener(function (e) {
    if (loadingFlow) return;
    if (e && e.isUiEvent) return;
    dirty = true;
    notifyChanged();
  });

  window.editor = {
    loadFlow: function (blocksJson, name, testable) {
      try {
        var blocks = typeof blocksJson === 'string' ? JSON.parse(blocksJson) : blocksJson;
        currentName = name || '';
        canTest = !!testable;
        loadingFlow = true;
        try {
          workspace.clear();
          Blockly.serialization.workspaces.load(flowToBlockly(blocks), workspace);
          workspace.clearUndo();
          try { workspace.scrollCenter(); } catch (e) {}
        } finally {
          loadingFlow = false;
          dirty = false;
        }
        document.getElementById('flowName').value = currentName;
        document.getElementById('btnTest').style.display = canTest ? 'inline-block' : 'none';
        var n = workspace.getAllBlocks(false).length;
        document.getElementById('status').textContent = n + ' 块积木';
      } catch (err) {
        document.getElementById('status').textContent = '加载失败: ' + err.message;
      }
    },
    getFlowJson: getFlowJson,
    getDirtyJson: function () { return dirty ? getFlowJson() : ''; }
  };

  function updateCount() {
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
