<#
.SYNOPSIS
  Gera, com o Word instalado, o mesmo documento em DOCX, DOC, RTF, ODT e XPS para os testes.
#>
param([Parameter(Mandatory)][string]$Out)
$ErrorActionPreference = 'Stop'
$dir = Join-Path $Out 'Documentos'
New-Item -ItemType Directory -Force $dir | Out-Null
$dir = (Resolve-Path $dir).Path
$word = New-Object -ComObject Word.Application
$word.Visible = $false
$word.DisplayAlerts = 0
try {
    $doc = $word.Documents.Add()
    $sel = $word.Selection
    function Add-Line([string]$text, [int]$style) { $sel.Style = $doc.Styles.Item($style); $sel.TypeText($text); $sel.TypeParagraph() }
    Add-Line 'Ata da reunião' -63
    foreach ($i in 1..3) {
        Add-Line "Assunto $i — aquisição de obras" -2
        $sel.Style = $doc.Styles.Item(-1)
        $sel.TypeText('O acervo receberá ')
        $sel.Font.Bold = 1; $sel.TypeText('doze títulos'); $sel.Font.Bold = 0
        $sel.TypeText(' de ficção, com '); $sel.Font.Italic = 1; $sel.TypeText('prioridade'); $sel.Font.Italic = 0
        $sel.TypeText(' para autores brasileiros. Ação, coração, pinguim — “aspas” e ')
        $sel.Font.Color = 255; $sel.TypeText('texto vermelho'); $sel.Font.Color = -16777216
        $sel.TypeText('.'); $sel.TypeParagraph()
        Add-Line 'Conferir estoque' -49
        Add-Line 'Aprovar orçamento' -49
    }
    $sel.Style = $doc.Styles.Item(-1)
    $t = $doc.Tables.Add($sel.Range, 3, 2)
    $t.Borders.Enable = 1
    $cells = @('Obra', 'Ano'), @('Dom Casmurro', '1899'), @('O Alienista', '1882')
    foreach ($r in 1..3) { foreach ($c in 1..2) { $t.Cell($r, $c).Range.Text = $cells[$r - 1][$c - 1] } }
    $doc.BuiltInDocumentProperties | Out-Null
    $formats = [ordered]@{ 'docx' = 16; 'doc' = 0; 'rtf' = 6; 'odt' = 23; 'xps' = 18 }
    foreach ($f in $formats.Keys) { $doc.SaveAs2((Join-Path $dir "Ata da reunião ($f).$f"), $formats[$f]) }
    $doc.Close(0)
} finally {
    $word.Quit(0)
    [void][Runtime.InteropServices.Marshal]::ReleaseComObject($word)
}
Get-ChildItem $dir | Select-Object Name, Length
