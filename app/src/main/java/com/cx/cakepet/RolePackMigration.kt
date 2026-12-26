package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject

/** Published 1.12 -> 1.20 only. The mapping contains no character-specific resource IDs. */
internal object RolePackMigration {
    const val SOURCE_VERSION = "1.12"
    const val UNMAPPED = "legacyUnmappedFunctions"
    private val paths = linkedMapOf(
        "f001" to "standby/pool",
        "f002" to "standby/static_pool",
        "f003" to "touch/lift_up/slow",
        "f004" to "touch/lift_up/left_medium",
        "f005" to "touch/lift_up/left_fast",
        "f006" to "touch/lift_up/right_medium",
        "f007" to "touch/lift_up/right_fast",
        "f008" to "touch/roll",
        "f009" to "touch/jump_down",
        "f010" to "snap/snap_head",
        "f011" to "snap/pool",
        "f012" to "snap/pat_head/pat_head",
        "f013" to "snap/feed/lure",
        "f014" to "snap/feed/lure_fail",
        "f015" to "snap/feed/eat",
        "f016" to "climb/leap/leap",
        "f017" to "climb/leap/landing",
        "f018" to "climb/forage/move",
        "f019" to "pat_head/pat_head",
        "f020" to "feed/lure",
        "f021" to "feed/lure_fail",
        "f022" to "feed/food",
        "f023" to "feed/eat",
        "f024" to "menu/preview",
        "f025" to "menu/summoned",
        "f026" to "standby/pool",
        "f027" to "standby/static_pool",
        "f028" to "pat_head/pat_head",
        "f040" to "menu/pool"
    )
    // Frozen functional schema. Update with the 1.20 contract before release.
    private const val skeleton = """{
  "functionGroups": [
    "待机",
    "拖动与抛掷",
    "吸附",
    "摸摸头",
    "投食",
    "攀岩及移动",
    "角色展示",
    "其他"
  ],
  "compoundConditions": {
    "c_idle": {
      "name": "非吸附待机",
      "description": "角色未被拖动、抛掷、飞跃或吸附，也不在吸引食物或前往觅食的过程中。移动开关不影响这个判断；待机不等于静止。",
      "group": "角色状态",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.throwing]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.flying]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.foodLureActive]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.forageTravelActive]",
              "==",
              false
            ]
          }
        ]
      }
    },
    "c_snap_idle": {
      "name": "吸附待机中",
      "description": "角色吸附在边缘，没有被拖动、抛掷、飞跃，也未受到食物吸引。",
      "group": "角色状态",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.throwing]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.flying]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.foodLureActive]",
              "==",
              false
            ]
          }
        ]
      }
    },
    "c_ready": {
      "name": "可以互动",
      "description": "角色未被拖动、抛掷或飞跃，可用于普通互动的条件判断。",
      "group": "角色状态",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.throwing]",
              "==",
              false
            ]
          },
          {
            "compare": [
              "[self.flying]",
              "==",
              false
            ]
          }
        ]
      }
    },
    "c_drag_slow": {
      "name": "轻晃拖动",
      "description": "移动开启时，角色正在被拖动，横向速度较低（包括几乎没有横向位移）。移动关闭时仍可手动拖动，但引擎不采样拖动速度。rw/s 表示每秒移动的角色显示宽度数。",
      "group": "玩家交互",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              ">",
              -1.5
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              "<",
              1.5
            ]
          }
        ]
      }
    },
    "c_drag_left_medium": {
      "name": "中速向左拖动",
      "description": "移动开启时，角色正在被玩家以中等横向速度向左拖动。移动关闭时仍可手动拖动，但引擎不采样拖动速度。rw/s 表示每秒移动的角色显示宽度数。",
      "group": "玩家交互",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              ">",
              -3.5
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              "<=",
              -1.5
            ]
          }
        ]
      }
    },
    "c_drag_left_fast": {
      "name": "快速向左拖动",
      "description": "移动开启时，角色正在被玩家快速向左拖动。移动关闭时仍可手动拖动，但引擎不采样拖动速度。rw/s 表示每秒移动的角色显示宽度数。",
      "group": "玩家交互",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              "<=",
              -3.5
            ]
          }
        ]
      }
    },
    "c_drag_right_medium": {
      "name": "中速向右拖动",
      "description": "移动开启时，角色正在被玩家以中等横向速度向右拖动。移动关闭时仍可手动拖动，但引擎不采样拖动速度。rw/s 表示每秒移动的角色显示宽度数。",
      "group": "玩家交互",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              ">=",
              1.5
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              "<",
              3.5
            ]
          }
        ]
      }
    },
    "c_drag_right_fast": {
      "name": "快速向右拖动",
      "description": "移动开启时，角色正在被玩家快速向右拖动。移动关闭时仍可手动拖动，但引擎不采样拖动速度。rw/s 表示每秒移动的角色显示宽度数。",
      "group": "玩家交互",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.dragging]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.relativeVx]",
              ">=",
              3.5
            ]
          }
        ]
      }
    },
    "c_throw": {
      "name": "正在抛掷",
      "description": "移动及抛掷开关开启，且角色正处于抛掷状态。",
      "group": "角色状态",
      "scope": "role",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.throwing]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.config.throwEnabled]",
              "==",
              true
            ]
          }
        ]
      }
    }
  },
  "functions": {
    "f_menu_open": {
      "name": "打开菜单",
      "scope": "role",
      "groups": [
        "其他"
      ],
      "conditions": {
        "signal": {
          "event": "input.holdReleased",
          "filters": [
            {
              "compare": [
                "[event.seconds]",
                ">=",
                0.5
              ]
            }
          ]
        }
      },
      "actions": [
        {
          "type": "menu.open"
        }
      ]
    },
    "f_menu_vibrate": {
      "name": "长按振动",
      "scope": "role",
      "groups": [
        "其他"
      ],
      "conditions": {
        "signal": {
          "event": "input.holdReached",
          "filters": [
            {
              "compare": [
                "[event.seconds]",
                "==",
                0.5
              ]
            }
          ]
        }
      },
      "actions": [
        {
          "type": "vibration.play",
          "duration": 30
        }
      ]
    },
    "f001": {
      "name": "普通待机",
      "groups": [
        "待机"
      ],
      "conditions": {
        "all": [
          {
            "compound": "c_idle"
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              true
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "avoidCurrent": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f002": {
      "name": "静止待机",
      "groups": [
        "待机"
      ],
      "conditions": {
        "all": [
          {
            "compound": "c_idle"
          },
          {
            "compare": [
              "[self.config.moveEnabled]",
              "==",
              false
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "avoidCurrent": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f003": {
      "name": "轻晃提起",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_drag_slow"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f004": {
      "name": "中速向左提起",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_drag_left_medium"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f005": {
      "name": "快速向左提起",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_drag_left_fast"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f006": {
      "name": "中速向右提起",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_drag_right_medium"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f007": {
      "name": "快速向右提起",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_drag_right_fast"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f008": {
      "name": "滚动",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "compound": "c_throw"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f009": {
      "name": "抛掷落地",
      "groups": [
        "拖动与抛掷"
      ],
      "conditions": {
        "event": "physics.throwEnded"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f010": {
      "name": "探头中",
      "groups": [
        "吸附"
      ],
      "conditions": {
        "event": "physics.snapEntered"
      },
      "actions": [
        {
          "type": "facing.randomize"
        },
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        },
        {
          "type": "vibration.play",
          "duration": 30
        }
      ]
    },
    "f011": {
      "name": "吸附待机",
      "groups": [
        "吸附"
      ],
      "conditions": {
        "compound": "c_snap_idle"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f012": {
      "name": "吸附摸摸头",
      "groups": [
        "摸摸头"
      ],
      "conditions": {
        "all": [
          {
            "event": "input.doubleTap"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          },
          {
            "compound": "c_ready"
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f019": {
      "name": "普通摸摸头",
      "groups": [
        "摸摸头"
      ],
      "conditions": {
        "all": [
          {
            "event": "input.doubleTap"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          },
          {
            "compound": "c_ready"
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f013": {
      "name": "吸附吸引",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.lureStarted"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ],
      "continuation": {
        "all": [
          {
            "compare": [
              "[self.foodLureActive]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          }
        ]
      }
    },
    "f014": {
      "name": "吸附吸引落空",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.lureLost"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          },
          {
            "compound": "c_ready"
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f015": {
      "name": "吸附投食",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.consumed"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              true
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f020": {
      "name": "普通吸引",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.lureStarted"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ],
      "continuation": {
        "all": [
          {
            "compare": [
              "[self.foodLureActive]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          }
        ]
      }
    },
    "f021": {
      "name": "普通吸引落空",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.lureLost"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          },
          {
            "compound": "c_ready"
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f023": {
      "name": "普通投食",
      "groups": [
        "投食"
      ],
      "conditions": {
        "all": [
          {
            "event": "food.consumed"
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f016": {
      "name": "飞跃",
      "groups": [
        "攀岩及移动"
      ],
      "conditions": {
        "event": "physics.leapStarted"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ],
      "continuation": {
        "all": [
          {
            "compare": [
              "[self.flying]",
              "==",
              true
            ]
          }
        ]
      }
    },
    "f017": {
      "name": "飞跃落地",
      "groups": [
        "攀岩及移动"
      ],
      "conditions": {
        "event": "physics.leapLanded"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    },
    "f018": {
      "name": "觅食移动",
      "groups": [
        "攀岩及移动"
      ],
      "conditions": {
        "event": "food.forageStarted"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ],
      "continuation": {
        "all": [
          {
            "compare": [
              "[self.forageTravelActive]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.snapped]",
              "==",
              false
            ]
          }
        ]
      }
    },
    "f022": {
      "name": "食物展示",
      "groups": [
        "投食"
      ],
      "scope": "food",
      "conditions": {
        "event": "object.created"
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        }
      ]
    },
    "f024": {
      "name": "首页预览",
      "groups": [
        "角色展示"
      ],
      "scope": "preview",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.previewSource]",
              "==",
              "preview"
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        }
      ]
    },
    "f025": {
      "name": "已召唤展示",
      "groups": [
        "角色展示"
      ],
      "scope": "preview",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.previewSource]",
              "==",
              "summoned"
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        }
      ]
    },
    "f026": {
      "name": "首页普通待机",
      "groups": [
        "角色展示"
      ],
      "scope": "preview",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.previewSource]",
              "==",
              "standby"
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        }
      ]
    },
    "f027": {
      "name": "首页静止待机",
      "groups": [
        "角色展示"
      ],
      "scope": "preview",
      "conditions": {
        "all": [
          {
            "compare": [
              "[self.previewSource]",
              "==",
              "static_pool"
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": []
        }
      ]
    },
    "f028": {
      "name": "首页点击反应",
      "groups": [
        "角色展示"
      ],
      "scope": "preview",
      "conditions": {
        "all": [
          {
            "event": "input.tap"
          },
          {
            "compare": [
              "[self.previewPatEnabled]",
              "==",
              true
            ]
          },
          {
            "compare": [
              "[self.previewSource]",
              "!=",
              "summoned"
            ]
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        }
      ]
    },
    "f040": {
      "name": "菜单动作",
      "groups": [
        "其他"
      ],
      "conditions": {
        "all": [
          {
            "event": "menu.actionSelected"
          },
          {
            "compound": "c_ready"
          }
        ]
      },
      "actions": [
        {
          "type": "animation.set",
          "modes": [],
          "interrupt": true
        },
        {
          "type": "thinking.set",
          "policy": "off",
          "pool": {}
        }
      ]
    }
  },
  "rules": {
    "r004": {
      "conditions": {
        "compound": "c_ready"
      },
      "selection": [
        {
          "type": "priority",
          "functions": [
            "f020",
            "f013",
            "f011",
            "f018",
            "f016",
            "f001",
            "f002"
          ]
        }
      ]
    }
  }
}"""
    private fun copy(value:Any?):Any? = when(value) {
        is JSONObject -> JSONObject(value.toString())
        is JSONArray -> JSONArray(value.toString())
        else -> value
    }

    /** Null means no migration. Only change the authored functional schema after conversion. */
    fun migrate(root:JSONObject):List<RolePackNormalizer.Issue>? {
        if(root.optString("version")!=SOURCE_VERSION) return null
        val source=root.optJSONObject("functions")
        val template=JSONObject(skeleton)
        val definitions=template.getJSONObject("functions")
        val output=JSONObject()
        val issues=mutableListOf<RolePackNormalizer.Issue>()
        val unmapped=JSONObject(root.optJSONObject(UNMAPPED)?.toString() ?: "{}")
        fun retain(path:String,value:Any?,reason:String) {
            unmapped.put(path,copy(value) ?: JSONObject.NULL)
            issues += RolePackNormalizer.Issue("格式不支持","functions/$path",reason,value?.toString())
        }
        fun leaf(path:String):Any? {
            val segments=path.split("/")
            var parent=source ?: return null
            for(segment in segments.dropLast(1)) parent=parent.optJSONObject(segment) ?: return null
            return parent.opt(segments.last())
        }
        if(source==null && root.has("functions")) retain("原始功能映射",root.opt("functions"),"原功能映射不是对象，已保留原值")
        val known=paths.values.toSet()
        val primaryIds=paths.keys.filter { it !in setOf("f026","f027","f028") }
        fun scan(node:JSONObject,prefix:String) {
            node.keys().forEach { key ->
                val path=if(prefix.isEmpty()) key else "$prefix/$key"
                val value=node.opt(key)
                if(path in known) {
                    if(value is JSONObject) value.keys().forEach { field ->
                        if(field !in setOf("modes","thinking","note","usage")) retain("$path/$field",value.opt(field),"旧功能的额外字段已保留")
                    }
                } else if(known.any { it.startsWith("$path/") } && value is JSONObject) scan(value,path)
                else if(key in setOf("note","usage") && value is String) unmapped.put(path,value)
                else retain(path,value,"没有对应的 1.20 功能路径，原配置已保留")
            }
        }
        source?.let { scan(it,"") }
        definitions.keys().forEach { id ->
            val fn=definitions.getJSONObject(id)
            val path=paths[id]
            if(path==null) { output.put(id,fn); return@forEach }
            val old=leaf(path) ?: return@forEach
            val primary=id in primaryIds
            val oldObject=old as? JSONObject
            val modes=when(old) { is JSONArray -> old; is JSONObject -> old.optJSONArray("modes"); else -> null }
            if(primary && modes==null) retain(path,old,"动画池格式不受支持，已生成空动画池供编辑")
            if(primary && modes!=null) {
                val invalid=EngineRegistry.items(modes).filter { it !is String || it.isBlank() || root.optJSONObject("modes")?.has(it)!=true }
                if(invalid.isNotEmpty()) retain("$path/modes",modes,"存在无效或缺失的动画引用，原动画池已保留")
                for(field in listOf("note","usage")) oldObject?.opt(field)?.let { fn.put(field,copy(it)) }
            }
            val oldThinking=oldObject?.optJSONObject("thinking")
            val actions=fn.getJSONArray("actions")
            EngineRegistry.objects(actions).forEach { action ->
                when(action.optString("type")) {
                    "animation.set" -> action.put("modes",JSONArray().apply {
                        EngineRegistry.items(modes).filterIsInstance<String>().forEach { put(it) }
                    })
                    "thinking.set" -> if(oldThinking!=null) {
                        oldThinking.keys().forEach { field -> if(field!="type") action.put(field,copy(oldThinking.opt(field))) }
                        action.put("policy",oldThinking.optString("policy","cycle"))
                        if(!oldThinking.has("pool")) action.put("pool",JSONObject())
                    }
                }
            }
            if(primary && oldObject?.has("thinking")==true) {
                if(oldThinking==null) retain("$path/thinking",oldObject.opt("thinking"),"碎碎念格式不受支持，原配置已保留")
                else if(EngineRegistry.objects(actions).none { it.optString("type")=="thinking.set" }) {
                    val pool=oldThinking.opt("pool")
                    val hasText=when(pool) { is JSONArray -> pool.length()>0; is JSONObject -> pool.length()>0; else -> pool!=null && pool!=JSONObject.NULL }
                    if(hasText || oldThinking.optString("policy","off")!="off")
                        retain("$path/thinking",oldThinking,"该适用对象暂不支持功能级碎碎念，原配置已保留")
                }
            }
            output.put(id,fn)
        }
        val rules=template.getJSONObject("rules")
        rules.keys().asSequence().toList().forEach { rid ->
            val rule=rules.getJSONObject(rid)
            val groups=JSONArray()
            EngineRegistry.objects(rule.optJSONArray("selection")).forEach { group ->
                val ids=EngineRegistry.strings(group.optJSONArray("functions")).filter(output::has)
                if(ids.size>1) groups.put(group.put("functions",JSONArray().apply { ids.forEach { put(it) } }))
            }
            if(groups.length()==0) rules.remove(rid) else rule.put("selection",groups)
        }
        root.put("functions",output)
        root.put("functionGroups",template.getJSONArray("functionGroups"))
        root.put(CompoundConditions.FIELD,template.getJSONObject("compoundConditions"))
        root.put("variables",JSONObject())
        root.put("rules",rules)
        root.put("gestureSchema",1)
        if(unmapped.length()>0) root.put(UNMAPPED,unmapped)
        root.put("version",RolePackageContract.VERSION)
        issues.add(0,RolePackNormalizer.Issue("已迁移","functions","1.12 功能映射已转换为 1.20 条件与行为；动画、文本及资源定义保留"))
        return issues
    }
}
