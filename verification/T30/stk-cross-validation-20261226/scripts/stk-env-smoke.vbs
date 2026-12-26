' STK02 环境冒烟：STK 11 COM 最小验证（VBS 版，2026-12-26 晚）
' 采用会话主控 2026-12-26 实测复核过的成功路径（交付目录 probe-stk-enum.vbs 同款）：
'   Visible=true 启动 -> Connect 'New / Scenario' -> 对象模型 Children.New 建对象
'   （枚举值经验发现：0..31 逐个试建后读 ClassName 回验，含 Facility，供场景2使用）
'   -> GetAccessToObject().ComputeAccess() 取 ACCESS-COUNT -> Quit 收口。
' PS 版（stk-env-smoke.ps1）实测：COM/Visible/Connect 建 scenario 均成功，但其 PS 后期绑定
' 调 Children.New(数字,名) 逐项失败且异常被吞，故枚举发现与建对象改回 VBS（主控复核模式）。
' 不使用 Connect 'New / Satellite'、'SetState'、'GetConnectors'（主控复核均失败）。
On Error Resume Next

Set app = CreateObject("STK11.Application")
If Err.Number <> 0 Then
  WScript.Echo "CREATE-FAIL: " & Err.Description
  WScript.Quit 2
End If
app.Visible = True
WScript.Echo "APP-CREATED"
WScript.Sleep 10000

Set root = app.Personality2
If Err.Number <> 0 Then
  WScript.Echo "ROOT-FAIL: " & Err.Description
  app.Quit
  WScript.Quit 2
End If

root.ExecuteCommand "New / Scenario Stk02Smoke"
If Err.Number <> 0 Then
  WScript.Echo "NEW-SCEN-FAIL: " & Err.Description
  app.Quit
  WScript.Quit 2
End If
WScript.Sleep 3000
Set sc = root.CurrentScenario
WScript.Echo "SCENARIO=" & sc.InstanceName

v = ""
On Error Resume Next
v = CStr(app.Version)
WScript.Echo "VERSION=[" & v & "]"

' 枚举经验发现：0..31 逐个试建，读 ClassName 回验（Satellite 供对空/下传对象，Facility 供场景2站/地面点）
satValue = -1
facValue = -1
For e = 0 To 31
  Err.Clear
  sc.Children.New e, "TryObj" & e
  If Err.Number <> 0 Then
    WScript.Echo "ENUM " & e & " NEW-ERR " & Err.Number & ": " & Err.Description
  Else
    Set child = sc.Children.GetItemByName("TryObj" & e)
    If Not child Is Nothing Then
      WScript.Echo "ENUM " & e & " = " & child.ClassName
      If child.ClassName = "Satellite" And satValue < 0 Then satValue = e
      If child.ClassName = "Facility" And facValue < 0 Then facValue = e
    Else
      WScript.Echo "ENUM " & e & " CREATED-BUT-NOT-FOUND"
    End If
  End If
Next
WScript.Echo "SAT-ENUM=" & satValue & " FAC-ENUM=" & facValue

If satValue < 0 Then
  WScript.Echo "SMOKE-FAIL: no satellite enum discovered"
  app.Quit
  WScript.Quit 1
End If

' 对象模型建对象（含 Facility，验证场景2所需枚举）
Err.Clear
Set sat1 = sc.Children.New(satValue, "Sat1")
Set sat2 = sc.Children.New(satValue, "Sat2")
If Err.Number <> 0 Then
  WScript.Echo "SATS-CREATE-FAIL: " & Err.Description
  app.Quit
  WScript.Quit 1
End If
WScript.Echo "SATS-CREATED-OM"
If facValue >= 0 Then
  Err.Clear
  sc.Children.New facValue, "Fac1"
  If Err.Number = 0 Then
    WScript.Echo "FAC1-CREATED-OM"
  Else
    WScript.Echo "FAC1-CREATE-FAIL: " & Err.Description
    Err.Clear
  End If
End If

' ComputeAccess（主控复核 ACCESS-COUNT=1）
Err.Clear
Set acc = sat1.GetAccessToObject(sat2)
acc.ComputeAccess
If Err.Number <> 0 Then
  WScript.Echo "ACCESS-FAIL: " & Err.Description
  app.Quit
  WScript.Quit 1
End If
n = acc.ComputedAccessIntervalTimes.Count
WScript.Echo "ACCESS-COUNT=" & n
If n > 0 Then
  WScript.Echo "FIRST-WINDOW: " & acc.ComputedAccessIntervalTimes(0, 0) & " -> " & acc.ComputedAccessIntervalTimes(0, 1)
End If

app.Quit
WScript.Echo "SMOKE-PASS"
WScript.Quit 0
