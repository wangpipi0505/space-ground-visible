' STK probe8: discover AgESTKObjectType enum values empirically, then full chain.
On Error Resume Next

Set app = CreateObject("STK11.Application")
If Err.Number <> 0 Then
  WScript.Echo "CREATE-FAIL: " & Err.Description
  WScript.Quit 1
End If
app.Visible = True
WScript.Echo "APP-CREATED"
WScript.Sleep 8000

Set root = app.Personality2
root.ExecuteCommand "New / Scenario Probe8"
WScript.Sleep 3000
Set sc = root.CurrentScenario
WScript.Echo "SCENARIO=" & sc.InstanceName

' enumerate enum values 0..25, record which class each creates
satValue = -1
facValue = -1
For v = 0 To 25
  Err.Clear
  sc.Children.New v, "TryObj" & v
  If Err.Number = 0 Then
    Set child = sc.Children.GetItemByName("TryObj" & v)
    If Not child Is Nothing Then
      WScript.Echo "ENUM " & v & " = " & child.ClassName
      If child.ClassName = "Satellite" Then satValue = v
      If child.ClassName = "Facility" Then facValue = v
    End If
  End If
Next
WScript.Echo "SAT-ENUM=" & satValue & " FAC-ENUM=" & facValue

If satValue >= 0 Then
  Err.Clear
  Set sat1 = sc.Children.New(satValue, "Sat1")
  Set sat2 = sc.Children.New(satValue, "Sat2")
  If Err.Number = 0 Then
    WScript.Echo "SATS-CREATED"
    Err.Clear
    root.ExecuteCommand "SetState */Satellite/Sat1 Classical J2Perturbation ""26 Dec 2026 00:00:00.000"" ""26 Dec 2026 02:00:00.000"" 60 ITRF95 6378137.0 298.257223563 7000000.0 0.0 35.0 155.0 0.0 0.0"
    If Err.Number <> 0 Then WScript.Echo "SETSTATE1-FAIL: " & Err.Description : Err.Clear
    root.ExecuteCommand "SetState */Satellite/Sat2 Classical J2Perturbation ""26 Dec 2026 00:00:00.000"" ""26 Dec 2026 02:00:00.000"" 60 ITRF95 6378137.0 298.257223563 7100000.0 0.0 35.0 155.0 0.0 352.0"
    If Err.Number <> 0 Then WScript.Echo "SETSTATE2-FAIL: " & Err.Description : Err.Clear
    If Err.Number = 0 Then WScript.Echo "SETSTATE-OK"

    Err.Clear
    Set acc = sat1.GetAccessToObject(sat2)
    acc.ComputeAccess
    If Err.Number = 0 Then
      n = acc.ComputedAccessIntervalTimes.Count
      WScript.Echo "ACCESS-COUNT=" & n
      If n > 0 Then
        WScript.Echo "FIRST-WINDOW: " & acc.ComputedAccessIntervalTimes(0, 0) & " -> " & acc.ComputedAccessIntervalTimes(0, 1)
      End If
    Else
      WScript.Echo "ACCESS-FAIL: " & Err.Description
    End If
  Else
    WScript.Echo "SATS-CREATE-FAIL: " & Err.Description
  End If
End If

WScript.Echo "PROBE8-END"
