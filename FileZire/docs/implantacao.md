# FileZire — guia de implantação

## Visão geral

| Peça | O que é | Onde roda |
|---|---|---|
| Servidor | API Ktor (JVM 17) + armazenamento de arquivos em disco | Linux (Docker) ou Windows (serviço) |
| Banco | PostgreSQL 14+ | mesmo servidor ou dedicado |
| Cliente | App Windows (MSI, instala por usuário, sem admin) | estações |

Os arquivos ficam em `FILEZIRE_STORAGE_DIR/blobs/ab/cd/<sha256>`. Um conteúdo idêntico é guardado uma vez só, mesmo que apareça em várias versões.

## Requisitos de dimensionamento

- **Disco**: some o tamanho de todas as versões que você pretende manter. O servidor recusa novos envios quando o espaço livre cai abaixo de `FILEZIRE_MIN_FREE_BYTES` (padrão 5 GiB). Os envios em andamento ocupam o tamanho do arquivo em `uploads/`.
- **Memória**: 1 a 2 GB para a JVM atendem mais de 100 usuários. Os envios são gravados parte por parte (8 MiB) e os downloads são transmitidos direto do disco, então o tamanho dos arquivos não aumenta o uso de memória.
- **Rede**: os uploads usam partes de `FILEZIRE_PART_SIZE`. Se houver proxy, ele precisa aceitar corpos desse tamanho.

## Variáveis de ambiente

| Variável | Obrigatória | Padrão | Descrição |
|---|---|---|---|
| `FILEZIRE_DB_URL` | sim | — | ex.: `jdbc:postgresql://localhost:5432/filezire` |
| `FILEZIRE_DB_USER` | sim | — | |
| `FILEZIRE_DB_PASSWORD` | não | vazio | |
| `FILEZIRE_JWT_SECRET` | sim | — | no mínimo 32 bytes aleatórios (`openssl rand -base64 48`). Se mudar, todos precisam fazer login de novo. |
| `FILEZIRE_STORAGE_DIR` | não | `data` | pasta dos arquivos |
| `FILEZIRE_TEMP_DIR` | não | `<STORAGE_DIR>/tmp` | envios em andamento. Precisa ficar em disco local quando `STORAGE_DIR` é uma pasta sincronizada |
| `FILEZIRE_ADMIN_LOGIN` | não | `admin` | admin criado na primeira partida, só se ainda não existir nenhum admin |
| `FILEZIRE_ADMIN_PASSWORD` | na 1ª partida | — | senha inicial do admin. A troca é obrigatória no primeiro acesso. |
| `FILEZIRE_PORT` | não | 8080 (8443 com TLS) | |
| `FILEZIRE_PART_SIZE` | não | 8388608 | tamanho da parte de upload em bytes (1–64 MiB) |
| `FILEZIRE_MIN_FREE_BYTES` | não | 5368709120 | reserva mínima de disco |
| `FILEZIRE_TLS_KEYSTORE` | não | — | keystore PKCS12 para HTTPS direto no servidor |
| `FILEZIRE_TLS_KEYSTORE_PASSWORD` | com TLS | — | |
| `FILEZIRE_TLS_ALIAS` | não | `filezire` | alias da chave no keystore |

As migrações do banco (Flyway) rodam sozinhas a cada partida. Se a configuração for inválida, o servidor não sobe e explica o motivo no log.

## Opção A — Linux com Docker

```bash
cd deploy
cp .env.example .env      # preencha DB_PASSWORD, JWT_SECRET, ADMIN_PASSWORD, STORAGE_PATH
docker compose up -d --build
curl http://localhost:8080/health   # {"status":"ok"}
```

## Opção B — Windows Server (serviço)

1. Instale o JDK/JRE 17 e o PostgreSQL. Crie o banco `filezire` e um usuário com permissão de dono nele.
2. No repositório, rode `gradlew :server:installDist` e copie `server/build/install/server` para, por exemplo, `C:\FileZire\server`.
3. Registre o serviço com o [WinSW](https://github.com/winsw/winsw). Salve como `C:\FileZire\filezire.xml`, ao lado de `filezire.exe` (o WinSW renomeado):

```xml
<service>
  <id>FileZire</id>
  <name>FileZire</name>
  <executable>C:\FileZire\server\bin\server.bat</executable>
  <env name="FILEZIRE_DB_URL" value="jdbc:postgresql://localhost:5432/filezire"/>
  <env name="FILEZIRE_DB_USER" value="filezire"/>
  <env name="FILEZIRE_DB_PASSWORD" value="..."/>
  <env name="FILEZIRE_JWT_SECRET" value="..."/>
  <env name="FILEZIRE_ADMIN_PASSWORD" value="..."/>
  <env name="FILEZIRE_STORAGE_DIR" value="D:\FileZire\storage"/>
  <env name="FILEZIRE_TLS_KEYSTORE" value="C:\FileZire\filezire.p12"/>
  <env name="FILEZIRE_TLS_KEYSTORE_PASSWORD" value="..."/>
  <onfailure action="restart" delay="10 sec"/>
  <log mode="roll-by-size"/>
</service>
```

Depois rode `filezire.exe install` e `filezire.exe start`. Proteja o XML com permissão de leitura só para administradores, porque ele contém segredos.

## Arquivos numa pasta do OneDrive/SharePoint

O servidor pode gravar os arquivos publicados numa pasta sincronizada pelo OneDrive. Assim, o conteúdo também fica no SharePoint. O servidor FileZire continua necessário: o link do SharePoint **não** substitui o endereço do servidor no cliente.

- Defina `FILEZIRE_STORAGE_DIR` como a pasta sincronizada (ex.: `C:\Users\<usuário>\OneDrive - Empresa\SERVIDOR`).
- Defina `FILEZIRE_TEMP_DIR` como uma pasta local fora do OneDrive. Isso evita sincronizar partes temporárias.
- Nunca coloque o banco de dados PostgreSQL dentro do OneDrive.
- Na pasta, marque "Sempre manter neste dispositivo". Arquivos que existem só na nuvem atrasam o primeiro download.
- Limitações: o espaço disponível passa a ser a cota do OneDrive/SharePoint (o limite por arquivo é de 250 GB). Se a sincronização estiver pendente, os arquivos já são servidos pelo FileZire normalmente, mas ainda não aparecem no SharePoint.

## HTTPS e acesso externo

O cliente se conecta por HTTPS. Escolha uma das duas formas:

- **TLS no próprio servidor**: gere um PKCS12 com certificado e chave. Exemplo para teste (em produção, use um certificado da CA da empresa ou público):
  `keytool -genkeypair -alias filezire -keyalg EC -groupname secp256r1 -validity 825 -storetype PKCS12 -keystore filezire.p12 -dname "CN=filezire.empresa.local" -ext SAN=dns:filezire.empresa.local`
- **Proxy reverso** (nginx, IIS ARR, Traefik): o proxy termina o TLS e repassa para a porta 8080. Ele precisa:
  - aceitar corpos de pelo menos `PART_SIZE` (nginx: `client_max_body_size 64m;`);
  - repassar o cabeçalho `Range` e não guardar respostas em buffer (nginx: `proxy_buffering off;`);
  - aceitar WebSocket em `/events` (`proxy_http_version 1.1`, cabeçalhos `Upgrade` e `Connection`);
  - usar timeouts de leitura longos (`proxy_read_timeout 3600s;`).

Para acesso de fora da rede, publique só a porta HTTPS, de preferência por proxy, VPN ou WAF. Todas as rotas exigem login, exceto `/health` e `/auth/login`. Depois de 5 senhas erradas seguidas, a conta fica bloqueada por 15 minutos.

**CA interna**: se o certificado for emitido por uma CA própria da empresa, cada usuário pode indicar o arquivo `.cer`/`.pem` dessa CA na tela "Configurar servidor" do cliente. A alternativa é instalar a CA no repositório de certificados da JVM do cliente.

## Backup

Faça os dois backups juntos, na mesma janela de tempo:

1. Banco: `pg_dump -Fc filezire > filezire.dump`
2. Arquivos: a pasta `FILEZIRE_STORAGE_DIR/blobs` (pode ser incremental, porque cada arquivo é imutável e tem o nome igual ao seu hash).

A pasta `uploads/` guarda só envios em andamento e não precisa de backup.

## Manutenção automática

A cada 6 horas o servidor:

- apaga rascunhos sem nenhuma atividade há mais de 7 dias, junto com seus envios incompletos;
- descarta sessões de upload expiradas;
- apaga do disco os conteúdos que não pertencem mais a nenhuma versão. Antes disso, espera 24 h de carência, para não atrapalhar um rascunho que esteja sendo criado.

Quando a limpeza remove algo, ela registra o resultado no log do servidor (`Limpeza: ...`).

## Cliente (estações)

- Instale com `FileZire-1.0.0.msi` (gerado por `gradlew :client:packageMsi`, em `client/build/compose/binaries/main/msi/`). A instalação é por usuário e não pede administrador.
- Para distribuir via GPO/Intune, use `msiexec /i FileZire-1.0.0.msi /qn`.
- No primeiro uso, informe o endereço do servidor. Por padrão, o app inicia com o Windows, minimizado na bandeja.
- Os dados locais ficam em `%APPDATA%\FileZire`: configurações, fila de transferências e sessão (o token é cifrado com DPAPI e só pode ser lido pelo próprio usuário do Windows).
- Para atualizar, instale o MSI de uma versão mais nova. O `upgradeUuid` fixo faz o novo MSI substituir o antigo.

## Ambiente de desenvolvimento

```bash
FILEZIRE_PORT=18080 ./gradlew :server:runDev   # PostgreSQL embutido, admin / admin-dev-123
./gradlew :client:run
./gradlew test                                  # testes do servidor (PostgreSQL embutido) e do cliente
FILEZIRE_IT_URL=http://localhost:18080 ./gradlew :client:test --tests '*LiveServerIT*'   # ponta a ponta
```

O `runDev` guarda os dados em `server/build/dev`. Se o processo for morto à força, o PostgreSQL embutido pode continuar rodando. Nesse caso, encerre o `postgres.exe` que estiver usando essa pasta.
