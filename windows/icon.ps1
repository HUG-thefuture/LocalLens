Add-Type -AssemblyName System.Drawing
$b=[Drawing.Bitmap]::new(128,128)
$g=[Drawing.Graphics]::FromImage($b)
$g.SmoothingMode='AntiAlias'
function New-RoundedBox($x,$y,$w,$h,$d){
  $p=[Drawing.Drawing2D.GraphicsPath]::new()
  $p.AddArc($x,$y,$d,$d,180,90)
  $p.AddArc(($x+$w-$d),$y,$d,$d,270,90)
  $p.AddArc(($x+$w-$d),($y+$h-$d),$d,$d,0,90)
  $p.AddArc($x,($y+$h-$d),$d,$d,90,90)
  $p.CloseFigure()
  return $p
}
$green=[Drawing.ColorTranslator]::FromHtml('#B8F872')
$g.FillPath([Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#143C34')),(New-RoundedBox 0 0 128 128 32))
$g.DrawPath([Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml('#E4F5EB'),8),(New-RoundedBox 22 25 84 78 34))
$g.FillEllipse([Drawing.SolidBrush]::new($green),72,39,20,20)
$pen=[Drawing.Pen]::new($green,8)
$pen.LineJoin=$pen.StartCap=$pen.EndCap='Round'
$g.DrawLines($pen,[Drawing.Point[]]@('38,84','55,62','75,85','90,72'))
$g.Dispose()
$b.Save("$pwd\.work\web\icon.png",[Drawing.Imaging.ImageFormat]::Png)
$icon=[Drawing.Icon]::FromHandle($b.GetHicon())
$out=[IO.File]::Create("$pwd\.work\icon.ico")
$icon.Save($out)
$out.Dispose()
$b.Dispose()
