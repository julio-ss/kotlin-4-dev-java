# Ferramenta Desktop de Testes de POS (CustRes) — Design

## Contexto e problema

A equipe valida configurações aplicadas pelo app CustRes em POS Android (ocultar apps/funções/recursos,
definir app como Launcher, desabilitar/habilitar apps, desabilitar/habilitar status bar e barra de
navegação) e roda testes/ciclos de verificação. Hoje isso é feito de forma manual e pouco confiável, sem
histórico nem relatório. O objetivo é uma ferramenta Desktop Windows (Kotlin + Compose for Desktop) que,
com o POS conectado via USB, permita rodar ciclos de teste (mapeados, selecionados ou criados pelo
usuário), acompanhar a execução em uma dashboard, manter histórico local, gerar relatório, e disparar
comandos ADB customizados — isoladamente ou junto com os testes.

CustRes é um app de terceiro/fechado já instalado nos POS: não temos seu código-fonte neste
repositório, então a validação é feita de forma "caixa-preta", via ADB (comandos de shell, `dumpsys`,
`settings`, package manager) e, quando necessário, testes instrumentados Android.

## Escopo desta spec

Cobre a arquitetura completa da ferramenta Desktop e o *contrato* de integração com testes
instrumentados. **Não cobre** o conteúdo dos casos de teste instrumentados específicos do CustRes — isso
fica para uma spec própria, pois é um projeto Android (UiAutomator) à parte, com considerações próprias
(permissões de sistema, device sob teste, etc.).

## Módulos

Reorganização do repositório atual (hoje um único módulo JVM/Compose Desktop) em três módulos Gradle:

- **`core`** — módulo JVM puro, sem dependência de UI. Contém: gerência de dispositivos ADB, modelo e
  execução de testes, comandos customizados, histórico e geração de relatório. Testável isoladamente
  (JUnit, sem Compose).
- **`app`** — o módulo Compose Desktop atual (`src/main`), consome `core` e implementa a UI/dashboard.
- **`instrumented-tests`** — módulo Android novo, tratado nesta spec apenas como contrato (como o
  Desktop instala/dispara/lê resultado). Conteúdo dos testes fica para depois.

`adb.exe` (Android platform-tools) é empacotado como recurso dentro do `app`, extraído para uma pasta de
trabalho local na primeira execução — não depende de Android SDK instalado na máquina do técnico.

## Camada de dispositivo (ADB)

- **`AdbClient`** (em `core`): executa o `adb.exe` embutido via `ProcessBuilder`.
  - Execução simples: `run(args: List<String>): AdbResult(exitCode, stdout, stderr)`.
  - Execução em streaming: `runStreaming(args: List<String>): Flow<String>` (linha a linha), usada
    durante testes/comandos para alimentar o log ao vivo da UI.
  - Todo comando é direcionado a um device específico via `-s <serial>`.
- **`DeviceManager`** (em `core`): faz polling periódico de `adb devices -l` (ex.: a cada 1-2s) e expõe
  `StateFlow<List<PosDevice>>`, onde `PosDevice` tem `serial`, `model`, `state`
  (`DEVICE` / `UNAUTHORIZED` / `OFFLINE`). Suporta múltiplos POS conectados simultaneamente; a UI permite
  selecionar um ou mais devices como alvo de uma ação.
- Se um device cai no meio de uma execução: o teste/comando corrente nesse device é marcado como
  **erro** (não "falha"), a execução nos demais devices selecionados continua normalmente, e o resultado
  parcial é registrado no histórico.

## Modelo de testes

`TestDefinition` unifica duas origens, ambas identificadas por `id`, `name`, `category` (ex.:
`CustRes/Launcher`, `CustRes/StatusBar`, `CustRes/AppsOcultos`):

- **Nativo** (código Kotlin, em `core`): implementa
  `interface TestCase { suspend fun run(device: PosDevice, adb: AdbClient): TestResult }`. Usado para
  verificações mais elaboradas que uma simples asserção de output, e — futuramente — para disparar
  testes instrumentados via `InstrumentationRunner` (ver contrato abaixo). Adicionar um teste nativo
  exige rebuild do app.
- **Customizado** (dado, JSON, editável na própria UI sem rebuild): formato mínimo:

  ```json
  {
    "id": "launcher-is-custres",
    "name": "Launcher definido como CustRes",
    "category": "CustRes/Launcher",
    "command": "shell cmd package resolve-activity -a android.intent.action.MAIN -c android.intent.category.HOME",
    "assertion": { "type": "contains", "value": "br.custres/.LauncherActivity" }
  }
  ```

  Tipos de asserção suportados: `equals`, `contains`, `notContains`, `regex`. Persistidos em
  `tests-custom.json` na pasta de dados do app.

Testes podem ser agrupados em **ciclos salvos** (listas nomeadas de `TestDefinition.id`, montadas pelo
usuário na tela de Testes), além de seleção ad-hoc (marcar testes avulsos e rodar).

### Execução

`TestRunner` (em `core`) recebe um conjunto de `TestDefinition` + uma lista de devices alvo:

- Entre devices: execução em **paralelo**.
- Dentro de um device: execução **sequencial**.
- Emite progresso incremental via `Flow` (para a UI atualizar status por teste em tempo real: pendente
  → rodando → passou/falhou/erro).
- Produz uma lista de `TestResult(testId, status, durationMs, command, rawOutput, expected, actual)` por
  device ao final.

## Comandos ADB customizados

- **`CustomCommand`**: `id`, `name`, `description`, `template` (texto livre do comando, sem restrição de
  conteúdo — inclusive comandos destrutivos como `reboot`/`uninstall`; a ferramenta é de uso técnico
  interno e confia no operador), `category` opcional. Template pode conter placeholders simples (ex.:
  `{package}`) preenchidos no momento de disparo.
- CRUD pela UI, persistido em `commands.json` na pasta de dados do app.
- Disparo com um clique:
  - **Isolado**, contra o(s) device(s) selecionado(s); ou
  - **Anexado a um ciclo de teste**, rodando antes/depois dos testes selecionados e registrado na mesma
    execução/histórico.

## Histórico e relatório

- Cada execução (ciclo de testes e/ou comandos) grava **um arquivo JSON** em
  `history/<device-serial>/<timestamp>.json`:

  ```json
  {
    "device": { "serial": "...", "model": "..." },
    "startedAt": "...",
    "finishedAt": "...",
    "overallStatus": "PASSED | FAILED | ERROR",
    "items": [
      { "type": "test", "id": "...", "name": "...", "status": "...", "durationMs": 0,
        "command": "...", "expected": "...", "actual": "..." },
      { "type": "command", "id": "...", "name": "...", "command": "...", "output": "..." }
    ]
  }
  ```

- Tela de **Histórico** na UI lista execuções passadas (lidas do diretório `history/`), filtráveis por
  device, data e resultado geral; permite abrir o detalhe de uma execução.
- **`ReportGenerator`** (em `core`): lê um ou mais arquivos de histórico e gera um **HTML autocontido**
  (sem dependências externas, CSS/JS inline) com resumo geral, tabela de resultados por item, e outputs
  brutos em seções colapsáveis. Pode ser aberto no navegador padrão ou salvo em disco.

## UI / Dashboard (Compose Desktop)

Janela única com navegação lateral entre telas:

1. **Dispositivos** — lista ao vivo de POS conectados via USB (via `DeviceManager`), status de cada um,
   seleção de quais usar como alvo.
2. **Testes** — testes nativos + customizados agrupados por categoria, seleção via checkbox, criação de
   ciclos salvos, botão "Rodar" contra os devices selecionados (navega para a tela de Execução).
3. **Execução (ao vivo)** — uma seção por device selecionado: status por teste (pendente/rodando/
   passou/falhou/erro) atualizando em tempo real + log de saída bruta; comandos customizados anexados
   aparecem na mesma linha do tempo do ciclo.
4. **Histórico** — lista de execuções passadas com filtros, abrir detalhe, gerar/abrir relatório HTML.
5. **Comandos customizados** — CRUD de comandos + disparo rápido; acessível standalone e a partir da
   tela de Testes (para anexar a um ciclo).

## Contrato para testes instrumentados (futuro)

`InstrumentationRunner` (interface definida em `core`, implementação real ligada a uma spec futura):

- `install(device, apkPath)` — instala o APK de teste no device (via `adb install`).
- `run(device, testPackage, testRunner, testClassOrMethod): Flow<InstrumentationEvent>` — dispara via
  `adb shell am instrument -w -r`, parseando o protocolo de status da instrumentação em eventos
  (`TestStarted`, `TestPassed`, `TestFailed(stackTrace)`, `RunFinished`) linha a linha.
- Um `TestCase` nativo pode delegar para essa interface, permitindo que testes instrumentados apareçam
  no mesmo catálogo/ciclo dos testes ADB simples, uma vez que o módulo `instrumented-tests` e seus casos
  concretos existam.

## Fora de escopo (por ora)

- Conteúdo real dos testes instrumentados do CustRes (spec própria).
- Autenticação/multiusuário — ferramenta de uso local por técnico.
- Distribuição/instalador automatizado além do empacotamento MSI já configurado no projeto.
