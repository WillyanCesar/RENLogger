param([string]$Source = 'ecu.zip', [string]$Destination = 'ecu_organizado.zip')
$ErrorActionPreference = 'Stop'
$map = [Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
$mappingFile = Join-Path $PSScriptRoot '../app/src/main/java/br/redlogger/EcuCategories.kt'
foreach ($match in [regex]::Matches([IO.File]::ReadAllText($mappingFile), '(?s)listOf\((.*?)\)\.forEach\s*\{\s*put\(it, "([^"]+)"\)')) {
    foreach ($group in ConvertFrom-Json ('[' + $match.Groups[1].Value + ']')) { $map.Add($group,$match.Groups[2].Value) }
}
if ($map.Count -lt 200) { throw 'Mapeamento incompleto' }
function Get-SafeGroupName([string]$GroupName) {
    $name = ($GroupName.Replace('/','_') -replace '[<>:"\\|?*\x00-\x1f]', '').Trim().TrimEnd('.')
    if (!$name) { return 'Sem_sigla' }
    if ($name -match '^(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(\.|$)') { return "_$name" }
    return $name
}
function Get-EntryDigest($Entry) {
    $inputStream = $Entry.Open()
    try { return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($inputStream)) }
    finally { $inputStream.Dispose() }
}
$archive = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Source).Path)
$outPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if (Test-Path -LiteralPath $outPath) { $archive.Dispose(); throw 'O arquivo de destino já existe' }
try {
    $reader = [IO.StreamReader]::new($archive.GetEntry('db.json').Open())
    try { $db = $reader.ReadToEnd() | ConvertFrom-Json -AsHashtable } finally { $reader.Dispose() }
    $directoryByGroup = [Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
    $claimedDirs = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $claimedPaths = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $aliases = [ordered]@{}
    $otherGroups = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $unindexed = [Collections.Generic.List[string]]::new()
    $counts = [ordered]@{}
    $original = [ordered]@{}
    $verified = [ordered]@{}
    $index = [Collections.Generic.List[object]]::new()
    $temp = "$outPath.partial"
    $output = [IO.Compression.ZipFile]::Open($temp,[IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($entry in $archive.Entries) {
            if (!$entry.Name) { continue }
            $ext = [IO.Path]::GetExtension($entry.Name).ToLowerInvariant()
            $category = '99_Outros'
            if ($entry.FullName -ceq 'db.json') {
                $path = 'db.json'
                $category = 'Indice'
            } elseif ($ext -eq '.gif' -and $entry.FullName.StartsWith('graphics/')) {
                $path = "$category/Imagens_compartilhadas/$($entry.FullName)"
            } else {
                $key = $entry.FullName -replace '\.layout$',''
                $row = $db[$key]
                $group = if ($row -and $row.group) { [string]$row.group } else { 'Sem_sigla' }
                if (!$row) { $unindexed.Add($entry.FullName) }
                if ($map.ContainsKey($group)) { $category = $map[$group] }
                else { [void]$otherGroups.Add($group) }
                if (!$directoryByGroup.ContainsKey($group)) {
                    $safe = Get-SafeGroupName $group
                    $folder = $safe
                    $suffix = 2
                    while (!$claimedDirs.Add("$category/$folder")) { $folder = "$safe--$suffix"; $suffix++ }
                    $directoryByGroup[$group] = $folder
                    if ($folder -cne $group) { $aliases["$category/$group"] = $folder }
                }
                $path = "$category/$($directoryByGroup[$group])/$($entry.Name)"
            }
            if (!$claimedPaths.Add($path)) { throw "Colisão de arquivos em $path" }
            if (!$counts.Contains($category)) { $counts[$category] = [ordered]@{json=0;layout=0;gif=0} }
            $kind = $ext.TrimStart('.')
            $counts[$category][$kind]++
            $original[$kind]++
            $dest = $output.CreateEntry($path,[IO.Compression.CompressionLevel]::Optimal)
            $dest.LastWriteTime = $entry.LastWriteTime
            $src = $entry.Open()
            $writer = $dest.Open()
            try { $src.CopyTo($writer) } finally { $writer.Dispose(); $src.Dispose() }
            $index.Add(@{ Source=$entry; Path=$path; Kind=$kind })
        }
    } finally { $output.Dispose() }
    $result = [IO.Compression.ZipFile]::OpenRead($temp)
    try {
        if ($result.Entries.Count -ne $index.Count) { throw 'Total de entradas diferente' }
        foreach ($item in $index) {
            $entry = $result.GetEntry($item.Path)
            if (!$entry -or $entry.Length -ne $item.Source.Length -or (Get-EntryDigest $entry) -ne (Get-EntryDigest $item.Source)) {
                throw "Conteúdo divergente em $($item.Path)"
            }
            $verified[$item.Kind]++
        }
    } finally { $result.Dispose() }
    Move-Item -LiteralPath $temp -Destination $outPath
    [ordered]@{
        Original=$original; Organizado=$verified; PorCategoria=$counts
        SiglasSanitizadas=$aliases; SiglasEmOutros=@($otherGroups | Sort-Object)
        ArquivosSemIndice=@($unindexed | Sort-Object)
    } | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 "$outPath.relatorio.json"
} finally { $archive.Dispose() }
