local bindClass = luajava.bindClass
local BottomSheetDialog = bindClass "com.google.android.material.bottomsheet.BottomSheetDialog"
local loadlayout = require "loadlayout"
-- applyEdgeToEdgePreference 原由全局工具 UiUtil 提供,1.7.0 移除后需自带
local Luadiv = require "luadiv"

return function(context)
  local dialog = BottomSheetDialog(context)
  return {
    setView = function(layout)
      dialog.setContentView(loadlayout(layout))
      dialog.window.decorView.systemUiVisibility = 2
      Luadiv.applyEdgeToEdgePreference(dialog.window, true)
      return dialog
    end
  }
end