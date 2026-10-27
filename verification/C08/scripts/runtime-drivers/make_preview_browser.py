from pathlib import Path
root=Path.cwd();s=(root/'verification/C08/scripts/browser_management.js').read_text(encoding='utf-8').split('  // 独立HTTP调用')[0]
s=s.replace("path:'output/playwright/c08-clear-diff.png',fullPage:true","path:'output/playwright/c08-clear-diff.png',fullPage:true,animations:'disabled'")
s+="  return {clearOriginalVisible:true,animationsDisabledForVisualCapture:true};\n}\n"
(root/'verification/C08/scripts/browser_clear_visual.js').write_text(s,encoding='utf-8')
