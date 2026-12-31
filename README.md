<p align="center">
  <img src="art/ninive.png" width="128" alt="Ícone do Nínive">
</p>

<h1 align="center">Nínive</h1>

<p align="center">
  Biblioteca, leitor e editor de <b>PDF, e-books, quadrinhos e documentos</b> para <b>Windows</b> e <b>Android</b>.<br>
  Feito 100% em Kotlin com Compose, sobre o motor <a href="https://mupdf.com/">MuPDF</a>.
</p>

<p align="center">
  <a href="https://github.com/Ald3b4r4n/Ninive/releases/latest"><b>⬇ Baixar a última versão</b></a>
</p>

<p align="center">
  <img src="docs/capturas/inicio.png" width="720" alt="Início da biblioteca no Windows">
</p>

O nome vem da biblioteca de Assurbanipal, em Nínive, uma das primeiras grandes bibliotecas organizadas do mundo.

## O que ele faz

### Biblioteca
- Você escolhe as pastas; o Nínive encontra os arquivos, mostra **a capa de cada um** e separa em **Quadrinhos, Livros, Documentos e Textos**.
- **Quadrinhos são agrupados por série e ordenados pelo número** da edição, lido do nome do arquivo (`Homem-Aranha 012.cbz`, `Batman_v2_015.cbr`, `X-Men #3.cbz`) ou do `ComicInfo.xml`. A série mostra quantas edições você tem, quantas já leu, quais números faltam e o botão **Continuar #n**.
- **Continuar lendo** e **Próxima edição** no início, favoritos, busca por título, série ou autor, ordenação, seleção de vários itens, edição dos dados (título, série, número, autor, leitura da direita para a esquerda).
- Os arquivos ficam onde estão: o Nínive não move nem copia nada.

<p align="center">
  <img src="docs/capturas/serie.png" width="49%" alt="Série de quadrinhos com as edições em ordem">
  <img src="docs/capturas/livros.png" width="49%" alt="Estante de livros com explicação ao passar o mouse">
</p>

### Leitor
- Uma página, **duas páginas** (lado a lado, como uma revista aberta) ou rolagem contínua; leitura da direita para a esquerda para mangá.
- **Quadrinhos (CBZ, CBR, CB7, CBT)**: **leitura quadro a quadro** (toque em um quadro para ampliar com câmera suave e fundo escurecido; deslize ou toque nas laterais para seguir na ordem de leitura; toque no centro ou faça pinça para voltar à página inteira) e **magnificação de balões de fala** em recorte de alta resolução (tocando no balão dentro do quadro, segurando na página inteira ou ativando o modo *Lupa de balões*, com controles `A−`/`A+`).
- E-books com **texto refluído**: tamanho da letra, fonte, margens, espaço entre linhas e alinhamento; a página onde você estava é mantida ao mudar o tamanho.
- Cores de leitura: normal, **sépia** e **escura** (também para quadrinhos e DjVu).
- Sumário, marcadores, miniaturas das páginas, **busca sem ligar para acentos**, seleção e cópia de texto, links internos.
- Zoom por pinça, **toque duplo** (amplia no ponto tocado; outro toque duplo volta ao tamanho da tela), Ctrl + roda ou teclado;
  com zoom, arraste a página com um dedo (ou com o mouse) para ver qualquer parte dela. Tela cheia (F11); a posição de leitura de cada arquivo é guardada.

<p align="center">
  <img src="docs/capturas/leitor-hq.png" width="49%" alt="Quadrinho em duas páginas">
  <img src="docs/capturas/leitor-sepia.png" width="49%" alt="Livro em sépia com o sumário aberto">
</p>

### Editor de PDF
- **Destacar, sublinhar e riscar** texto, caneta livre, retângulo, elipse, linha e seta, **caixa de texto**, notas, imagens e **assinatura** desenhada (guardada para as próximas vezes).
- **Corrigir texto** de uma linha do PDF, **tarjar** (apaga de verdade o conteúdo por baixo), preencher **formulários**.
- **Organizar páginas**: girar, mover, apagar, página em branco, inserir outro PDF ou imagem, extrair páginas para um PDF novo.
- Desfazer/refazer, salvar ou salvar uma cópia, **proteger com senha**.
- Qualquer outro formato pode ser **exportado para PDF**.

<p align="center">
  <img src="docs/capturas/editor-pdf.png" width="49%" alt="Editor de PDF com destaque, sublinhado, seta, texto e nota">
  <img src="docs/capturas/paginas.png" width="49%" alt="Organizar páginas do PDF">
</p>

### No celular

<p align="center">
  <img src="docs/capturas/celular-quadrinhos.png" width="240" alt="Quadrinhos no celular">
  <img src="docs/capturas/celular-leitor.png" width="240" alt="Leitor de quadrinhos no celular">
</p>

### Tema escuro, ajustes e Sobre

<p align="center">
  <img src="docs/capturas/escuro.png" width="49%" alt="Biblioteca no tema escuro">
  <img src="docs/capturas/leitor-escuro.png" width="49%" alt="Livro com cores escuras">
</p>
<p align="center">
  <img src="docs/capturas/ajustes.png" width="49%" alt="Ajustes">
  <img src="docs/capturas/sobre.png" width="49%" alt="Tela Sobre com verificação de atualização">
</p>

Todo botão tem uma **explicação ao passar o mouse** (pode ser desligada nos ajustes). A tela **Sobre** procura atualizações no
GitHub Releases: baixa, confere o SHA-256 (e, no Android, o pacote e a assinatura) e abre o instalador.

## Fontes online

Em **Adicionar → Fontes online**, escolha Nozomanu Fushi, Comix, SóQuadrinhos (Marvel) ou o Almanaque da Mônica no Internet Archive. A navegação usa o WebView do Android ou uma janela do Nínive com o Microsoft Edge WebView2 Runtime no Windows.

Para ler offline, use o download oferecido pelo site e confirme a transferência. Mantenha a janela aberta até terminar. O Nínive importa arquivos PDF, EPUB, CBZ, CBR, CB7, CBT, MOBI e DJVU. Páginas que só oferecem leitura online não são convertidas em arquivos. No Windows, o botão **Downloads** mostra as transferências e o leitor de PDF permite salvar uma cópia.

O filtro local bloqueia domínios conhecidos de publicidade e limita pop-ups. Anúncios hospedados pelo próprio site ainda podem aparecer. Ao abrir uma fonte, você se conecta diretamente ao site e ele pode usar cookies.

## Formatos

| Tipo | Formatos | Observações |
|---|---|---|
| PDF | `.pdf` | Leitura e edição completas |
| E-books | `.epub` (refluído e layout fixo), `.mobi`, `.azw3`, `.kfx`, `.fb2`, `.iba` | Kindle e Apple Books sem DRM; KFX e IBA com o texto e as imagens |
| Quadrinhos | `.cbz`, `.cbr`, `.cb7`, `.cbt`, `.djvu` | Também `.zip`, `.rar`, `.7z` e `.tar` com imagens |
| Texto | `.txt`, `.md`, `.log`, `.nfo` | Editor de texto embutido; mantém a codificação e as quebras de linha do arquivo |
| Documentos | `.docx`, `.doc`, `.odt`, `.rtf`, `.pages` | Convertidos para leitura, com títulos, listas, tabelas e imagens |
| Página fixa | `.xps`, `.oxps`, `.ps`, `.eps` | PostScript pelo Ghostscript |

Arquivos com DRM (Kindle, Adobe) não podem ser abertos, como em qualquer leitor livre.

## Downloads

Cada [release](https://github.com/Ald3b4r4n/Ninive/releases) traz:

| Arquivo | Plataforma |
|---|---|
| `Ninive-x.y.z-android.apk` | Android 8.0 ou mais novo, 64 bits (arm64) |
| `Ninive-x.y.z-windows-setup.exe` | Instalador para Windows 10/11 (64 bits) |
| `Ninive-x.y.z-windows.msi` | Pacote MSI para Windows |
| `Ninive-x.y.z-windows-portable.zip` | Versão portátil (dados na própria pasta, sem atualização automática) |
| `SHA256SUMS.txt` | Somas para conferir os arquivos |

Os pacotes do Windows já trazem o Java. As fontes online usam o WebView2 Runtime. No Android, permita o **acesso a todos os arquivos**
quando o app pedir: com ele, o Nínive tem seu próprio navegador de pastas e aceita **qualquer pasta**, inclusive a raiz de
Download e o cartão de memória (o seletor do Android recusa algumas delas).

## Novidades da 1.1.8

- As sete fontes online agora restringem redirecionamentos e pop-ups para impedir que anúncios substituam a página de leitura.
- O filtro bloqueia novos domínios de publicidade e oculta banners e sobreposições conhecidos no Android e no Windows.

A proteção pode impedir a abertura de links e downloads hospedados fora dos domínios permitidos. Anúncios servidos pelo próprio site ainda podem aparecer.

## Novidades da 1.1.7

- Três novas fontes online em **Adicionar → Fontes online**. Agora são sete, incluindo MANGA MILLION, Comikey Brasil e Manhwa18 (18+).
- Abra **☰** no Android ou **Capítulos** no Windows para consultar o histórico da fonte e retomar a leitura.
- Nas seis fontes que receberam o novo menu, você também pode marcar a leitura manualmente. A posição salva depende das páginas e dos controles que cada site disponibiliza. O histórico fica no aparelho.

## Novidades da 1.1.6

- No Nozomanu Fushi, a lista de capítulos mostra o que você já leu, o que está em andamento e quantos capítulos terminou.
- Ao reabrir a fonte, você volta à última página e à posição em que parou. Use **Capítulos** para acessar a lista e **Continuar lendo** para retomar a leitura.
- No Android, a barra de navegação ganhou atalhos para voltar, atualizar e fechar.

O histórico começa nesta versão e fica salvo localmente em cada aparelho.

## Novidades da 1.1.5

- No Android, use dois dedos para ampliar ou reduzir as páginas das fontes online.
- **Internet Archive Monica** mantém o acesso ao almanaque e ao PDF na mesma página. O atalho duplicado foi removido.
- O filtro bloqueia os destinos de publicidade relatados. No Comix, a navegação fica restrita a comix.li e seus subdomínios. Imagens externas continuam permitidas, mas links e downloads que exigem navegar para outro domínio podem não abrir.

## Novidades da 1.1.4

- Acesse as quatro fontes em **Adicionar → Fontes online**, com filtro de anúncios e pop-ups.
- Importe downloads compatíveis para ler offline. A disponibilidade depende de cada site.
- No Windows, a navegação requer o Microsoft Edge WebView2 Runtime.

## Novidades da 1.1.3

- **Menu sempre acessível nos quadrinhos (CBZ/CBR/CB7/CBT)**: ao sair do foco de quadro, a barra superior e a barra inferior voltam automaticamente; mesmo se você ocultar as barras na página inteira, tocar na área vazia acima/abaixo da página, nas faixas superior/inferior ou no botão discreto `⌄` no canto superior direito reexibe o menu na hora.
- **Ligar/desligar o modo Quadros e Balões em 1 toque**: o botão dedicado na barra superior agora alterna diretamente entre ligado e desligado sem precisar fechar e abrir a revista novamente.

## Novidades da 1.1.2

- **Zoom livre dentro dos quadros em foco (CBZ/CBR/CB7/CBT)**: dentro de um quadro ampliado, faça pinça, dê toque duplo (ou use `Ctrl + roda` / `+` e `−` no Windows) para aproximar até `4,5×` e arraste em qualquer direção; o botão `2,0×` no topo (ou outro toque duplo) volta ao enquadramento do quadro, e tocar nos balões continua funcionando mesmo com zoom.
- **Detecção em quadros distantes e panorâmicos**: ao entrar em um quadro, o Nínive faz uma segunda passada em alta resolução (`840px`) combinando o modelo ONNX com detecção estrita de caixas de legenda coloridas com contorno escuro, reconhecendo falas e legendas pequenas que antes sumiam na escala da página inteira.

## Novidades da 1.1.1

- **Detecção de quadros e balões por IA embutida (100% offline)**: agora o Nínive já traz empacotado o modelo leve `YOLOv13n` (`ninive_layout.onnx`, 9,7 MB, licença Apache-2.0) treinado em HQs, BD e mangás, detectando quadros com calhas coloridas, balões cruzando bordas, quadros encaixados (*inset*) e páginas duplas (divididas em esquerda/direita), mantendo o detector heurístico aprimorado como fallback.
- **Uso bem mais simples e direto**: o botão no topo do leitor de quadrinhos (`Ler quadro a quadro`) amplia o 1º quadro em um único toque, sem menu complexo; dentro do quadro, o botão **Balão** e o toque direto sobre as falas ampliam o texto com cabeçalho no tema do app (corrigindo o contraste da barra de status no Android) e sem botões duplicados. Resposta de toque mais rápida (`180 ms`) e ampliação direta de balões também em páginas *splash*.

## Novidades da 1.1.0

- **Quadrinhos (CBZ, CBR, CB7 e CBT) — Leitura quadro a quadro**: toque em qualquer quadro da página para ampliar com animação suave de câmera e escurecimento do restante da página. Avance ou volte na ordem de leitura (ocidental ou mangá) deslizando, tocando nas laterais ou pela barra flutuante `< 1 / N >`; toque no centro ou faça pinça para retornar à página inteira.
- **Magnificação de balões de fala**: dentro de um quadro ampliado, toque no balão para destacá-lo em recorte de alta resolução (via `BitmapRegionDecoder` no Android e recorte direto Skia no Windows) com controles `A−` / `A+`. Na página inteira, ative o modo **Lupa de balões** no topo do leitor — ou use toque longo (Android) / clique direito ou `Shift+Clique` (Windows) — para ampliar um balão diretamente sem dar zoom no quadro.
- **Detecção offline (Heurística + ONNX Runtime)**: projeção recursiva de calhas, fallback por componentes conectados, detecção de balões, cache persistente em disco por SHA-256 com pré-carregamento da página seguinte, e camada `OnnxPageLayoutDetector` pronta para modelos YOLOv8/YOLOv11 em `models/ninive_layout.onnx` com fallback automático.
- Os demais formatos (PDF, e-books, documentos e textos) permanecem inalterados.

## Novidades da 1.0.4

- PDF: com zoom, arraste com um dedo ou com o mouse para ir a qualquer ponto da página, inclusive na diagonal. Antes, na rolagem contínua (o modo padrão dos PDFs) e com o mouse, a página não saía do lugar.
- A pinça e o toque duplo ampliam no ponto tocado, e dois dedos movem a página mesmo com uma ferramenta de edição escolhida.
- Editor: com Caixa de texto, Nota, Corrigir texto ou Mover (fora de uma anotação), arrastar move a página ampliada. Caneta, marca-texto e formas continuam desenhando.
- Rolagem contínua: o começo e o fim do documento não ficam mais escondidos atrás das barras.
- Windows: com zoom, para selecionar texto segure o botão um instante antes de arrastar. **Shift + roda** anda para os lados.

## Novidades da 1.0.3

- Leitor: com zoom, dá para empurrar a página para fora das barras de cima e de baixo e ver o topo e o fundo inteiros (antes, títulos no alto da página ficavam escondidos atrás da barra e não dava para chegar a eles).

## Novidades da 1.0.2

- Leitor: **toque duplo** liga e desliga o zoom (no Windows, clique duplo); a pinça continua funcionando.
- Leitor: com a página ampliada, arraste com um dedo para percorrer a imagem, inclusive com o dedo que sobra depois da pinça.
- Com zoom, tocar na borda não vira mais a página por engano; o toque simples espera um instante para não confundir com o toque duplo.

## Novidades da 1.0.1

- Android: escolher qualquer pasta da biblioteca, inclusive **Download**, pelo navegador de pastas do próprio Nínive.
- Android: corrigido o fechamento ao abrir quadrinhos com colchetes no nome, como `[Site]Guerras_Secretas_01[2015].cbz`.
- Arquivos novos são lidos fora da thread da tela (sem travar ao adicionar arquivos grandes).

## Estrutura

```
core/      Abertura e conversão dos formatos, edição de PDF, biblioteca e atualização — Kotlin/JVM
fitz/      Ponte Java do MuPDF (desktop)
ui/        Interface Compose compartilhada pelo Windows e pelo Android
desktop/   App Windows (Compose Multiplatform), instalador e capturas de tela
android/   App Android (Jetpack Compose)
native/    Scripts que compilam MuPDF, DjVuLibre e Ghostscript (Windows x64 e Android arm64)
art/       Ícone; scripts/make_icon.py gera todas as variações
scripts/   Build, publicação e geração de amostras para os testes
```

## Compilar

Requisitos: JDK 17 e Android SDK (`local.properties` com `sdk.dir`). Não é preciso Android Studio nem emulador.
As bibliotecas nativas são geradas uma vez por `native/build-all.sh` (MSYS2 + llvm-mingw + Android NDK).

```powershell
# Tudo: testes, APK, instalador, MSI e portátil em dist\; depois apaga os resíduos de build
.\scripts\build.ps1

# Partes isoladas (cache do Gradle e temporários ficam dentro da pasta do projeto)
.\scripts\gradle.ps1 :core:test
.\scripts\gradle.ps1 :desktop:gestures
.\scripts\gradle.ps1 :desktop:screenshots
.\scripts\gradle.ps1 :android:assembleRelease

# Publicar dist\ como release e apagar as releases antigas
.\scripts\release.ps1
```

O APK é assinado pela chave indicada em `keystore.properties` (fora do Git). Guarde uma cópia dela: sem a mesma chave o
Android não aceita atualizar o app instalado.

## Licença

[GNU AGPL-3.0 ou posterior](LICENSE), a mesma do MuPDF, que o Nínive usa. Também usa DjVuLibre (GPL), Ghostscript (AGPL),
ONNX Runtime (MIT), modelo de detecção de quadros e balões [`YOLOv13n`](https://huggingface.co/Gunnm92/comic-panel-bubble-detection-yolo13n) (Apache-2.0),
Apache POI, Commons Compress, junrar e XZ for Java.

Desenvolvido por **Antônio Rafael** — A&R Software Development.
