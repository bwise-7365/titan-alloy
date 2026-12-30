# Exports qdc-icon.svg to qdc.ico (all sizes) and qdc.png (256 px). Needs Inkscape 1.x.
#   powershell -ExecutionPolicy Bypass -File images\export-icons.ps1
param(
    [string]$OutDir = $PSScriptRoot,
    [string]$Inkscape = 'C:\Program Files\Inkscape\bin\inkscape.com'
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$sizes = 16, 20, 24, 32, 40, 48, 64, 96, 128, 256
$svg = Join-Path $PSScriptRoot 'qdc-icon.svg'
if (-not (Test-Path -LiteralPath $Inkscape)) {
    $found = Get-Command inkscape -ErrorAction SilentlyContinue
    if (-not $found) { throw "Inkscape was not found at '$Inkscape'. Pass its path with -Inkscape." }
    $Inkscape = $found.Source
}
$OutDir = (New-Item -ItemType Directory -Force -Path $OutDir).FullName
$work = Join-Path ([IO.Path]::GetTempPath()) ('qdc-icons-' + [guid]::NewGuid())
[void](New-Item -ItemType Directory -Path $work)

try {
    $actions = foreach ($size in $sizes) {
        "export-id:icon-$size;export-id-only;export-filename:$work\$size.png;export-do"
    }
    & $Inkscape $svg "--actions=$($actions -join ';')" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Inkscape failed with exit code $LASTEXITCODE." }

    # Any opaque colour that is not written in the SVG comes from an edge between pixels.
    $colours = @{}
    foreach ($match in [regex]::Matches([IO.File]::ReadAllText($svg), '#([0-9a-fA-F]{6})\b')) {
        $colours[[Convert]::ToInt32($match.Groups[1].Value, 16)] = $true
    }

    $frames = foreach ($size in $sizes) {
        $file = "$work\$size.png"
        if (-not (Test-Path -LiteralPath $file)) { throw "Inkscape did not export icon-$size." }
        $image = New-Object Drawing.Bitmap $file
        $stream = New-Object IO.MemoryStream
        $writer = New-Object IO.BinaryWriter $stream
        try {
            if ($image.Width -ne $size -or $image.Height -ne $size) {
                throw "icon-$size exported as $($image.Width)x$($image.Height). A shape is misplaced or the frame has the wrong size."
            }
            # Windows icons store small sizes as a bottom-up 32-bit bitmap followed by a 1-bit mask.
            $stride = [int]([Math]::Ceiling($size / 32) * 4)
            $mask = New-Object byte[] ($stride * $size)
            $writer.Write([int]40); $writer.Write([int]$size); $writer.Write([int]($size * 2))
            $writer.Write([int16]1); $writer.Write([int16]32)
            for ($i = 0; $i -lt 6; $i++) { $writer.Write([int]0) }
            for ($y = $size - 1; $y -ge 0; $y--) {
                for ($x = 0; $x -lt $size; $x++) {
                    $pixel = $image.GetPixel($x, $y)
                    if ($pixel.A -eq 0) {
                        $at = ($size - 1 - $y) * $stride + ($x -shr 3)
                        $mask[$at] = $mask[$at] -bor (128 -shr ($x -band 7))
                        $writer.Write([int]0)
                        $image.SetPixel($x, $y, [Drawing.Color]::FromArgb(0))
                        continue
                    }
                    if ($pixel.A -ne 255 -or -not $colours.ContainsKey($pixel.ToArgb() -band 0xFFFFFF)) {
                        throw "icon-$size has a blurred pixel at $x,$y. Move its shapes onto whole pixels."
                    }
                    $writer.Write([int]$pixel.ToArgb())
                }
            }
            $writer.Write($mask)
            if ($size -eq 256) {
                $stream.SetLength(0)
                $image.Save($stream, [Drawing.Imaging.ImageFormat]::Png)
            }
            [pscustomobject]@{ Size = $size; Bytes = $stream.ToArray() }
        } finally {
            $image.Dispose(); $writer.Dispose()
        }
    }

    $stream = New-Object IO.MemoryStream
    $writer = New-Object IO.BinaryWriter $stream
    $writer.Write([int16]0); $writer.Write([int16]1); $writer.Write([int16]$frames.Count)
    $offset = 6 + 16 * $frames.Count
    foreach ($frame in $frames) {
        $edge = [byte]($frame.Size % 256)
        $writer.Write($edge); $writer.Write($edge); $writer.Write([int16]0)
        $writer.Write([int16]1); $writer.Write([int16]32)
        $writer.Write([int]$frame.Bytes.Length); $writer.Write([int]$offset)
        $offset += $frame.Bytes.Length
    }
    foreach ($frame in $frames) { $writer.Write([byte[]]$frame.Bytes) }
    # Nothing is written until every size has passed its checks.
    [IO.File]::WriteAllBytes((Join-Path $OutDir 'qdc.ico'), $stream.ToArray())
    [IO.File]::WriteAllBytes((Join-Path $OutDir 'qdc.png'), $frames[-1].Bytes)
    "Exported $($frames.Count) sizes to $OutDir"
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force
}
