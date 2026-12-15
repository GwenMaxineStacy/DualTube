$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$root = Split-Path $PSScriptRoot
$mobile = "$root/mobile/smarttubetv/src/stmobile/res"
$tv = "$root/tv/smarttubetv/src"
$shellPath = 'M 14 4 L 49 4 C 78 4 97 23 97 50 C 97 77 78 96 49 96 L 14 96 C 7 96 3 92 3 85 L 3 15 C 3 8 7 4 14 4 Z'
$playPath = 'M 37 28 C 35 27 33 28 33 31 L 33 69 C 33 72 35 73 37 72 L 72 52 C 74 51 74 49 72 48 Z'
function Convert-IconPath($data) {
    $path = [Drawing.Drawing2D.GraphicsPath]::new()
    $tokens = $data.Split(' ')
    $index = 0
    while ($index -lt $tokens.Length) {
        $op = $tokens[$index++]
        if ($op -eq 'Z') { $path.CloseFigure(); break }
        if ($op -eq 'C') {
            $firstX = [int]$tokens[$index++]
            $firstY = [int]$tokens[$index++]
            $secondX = [int]$tokens[$index++]
            $secondY = [int]$tokens[$index++]
        }
        $endX = [int]$tokens[$index++]
        $endY = [int]$tokens[$index++]
        if ($op -eq 'C') { $path.AddBezier($startX,$startY,$firstX,$firstY,$secondX,$secondY,$endX,$endY) }
        if ($op -eq 'L') { $path.AddLine($startX,$startY,$endX,$endY) }
        $startX = $endX
        $startY = $endY
    }
    return $path
}
$body = Convert-IconPath $shellPath
$play = Convert-IconPath $playPath
$red = [Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(255,255,0,40))
function Write-Icon($file,$width,$height,$size,$black) {
    $bitmap = [Drawing.Bitmap]::new($width,$height)
    $canvas = [Drawing.Graphics]::FromImage($bitmap)
    if ($black) { $canvas.Clear([Drawing.Color]::Black) }
    $canvas.SmoothingMode = 'AntiAlias'
    $canvas.PixelOffsetMode = 'HighQuality'
    $canvas.TranslateTransform(($width-$size)/2,($height-$size)/2)
    $canvas.ScaleTransform($size/100,$size/100)
    $canvas.FillPath($red,$body)
    $canvas.FillPath([Drawing.Brushes]::White,$play)
    $bitmap.Save($file,[Drawing.Imaging.ImageFormat]::Png)
    $canvas.Dispose()
    $bitmap.Dispose()
}
foreach ($density in @{mdpi=48;hdpi=72;xhdpi=96;xxhdpi=144;xxxhdpi=192}.GetEnumerator()) {
    $size = $density.Value
    $folder = "$mobile/mipmap-$($density.Key)"
    Write-Icon "$folder/app_icon.png" $size $size ($size*.9) $false
    Write-Icon "$folder/app_icon_alt.png" $size $size ($size*.72) $true
}
foreach ($variant in 'main','ststable','stbeta','stfdroid') {
    $folder = "$tv/$variant/res/mipmap-nodpi"
    Write-Icon "$folder/app_banner.png" 640 360 230 $true
    Write-Icon "$folder/app_icon.png" 320 320 216 $true
    if ($variant -eq 'main') { Write-Icon "$folder/app_icon_alt.png" 320 320 216 $true }
    else { Write-Icon "$folder-v30/app_icon.png" 320 320 216 $true }
    foreach ($name in 'app_logo','app_logo_semi_red','app_logo_semi_grey') {
        Write-Icon "$folder/$name.png" 180 180 166 $false
    }
}
foreach ($name in 'ic_launcher_foreground','ic_launcher_monochrome','dualtube_mark') {
    $size = if ($name -eq 'dualtube_mark') { 26 } else { 108 }
    $viewport = if ($name -eq 'dualtube_mark') { 100 } else { 180 }
    $offset = ($viewport-100)/2
    $paths = if ($name -eq 'ic_launcher_monochrome') {
        "<path android:fillColor=`"#FFFFFF`" android:fillType=`"evenOdd`" android:pathData=`"$shellPath $playPath`" />"
    } else {
        "<path android:fillColor=`"#FF0028`" android:pathData=`"$shellPath`" />`n        <path android:fillColor=`"#FFFFFF`" android:pathData=`"$playPath`" />"
    }
    $xml = @"
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="${size}dp" android:height="${size}dp"
    android:viewportWidth="$viewport" android:viewportHeight="$viewport">
    <group android:translateX="$offset" android:translateY="$offset">
        $paths
    </group>
</vector>
"@
    [IO.File]::WriteAllText("$mobile/drawable/$name.xml", $xml.Replace("`r","")+"`n")
}
