# FileZire

Repositório de arquivos técnicos (imagens de SO, SDKs, manuais, release notes) com controle de versões, bloqueio de duplicidade e notificações no Windows.

- **Servidor** (`server/`): API Ktor + PostgreSQL + armazenamento por conteúdo (SHA-256). Envios em partes, retomáveis e verificados; downloads com `Range`.
- **Cliente** (`client/`): app Windows (Compose Desktop) com fila de transferências retomável, ícone na bandeja e avisos nativos.
- **FileZire Servidor** (`host/`): app de bandeja do Windows que hospeda o servidor num PC comum (PostgreSQL embutido), mostra se está online e quem está conectado, e publica o endereço na internet pelo Tailscale Funnel.
- **Compartilhado** (`shared/`): DTOs, códigos de erro e regras de versão.

## Regras principais

- Três perfis: **Admin** (usuários, catálogo, descontinuação, correção de release notes com histórico), **Publicador** (envia e publica) e **Leitor**.
- Toda versão é de **Produção** ou de **Teste** (escolha obrigatória; o Admin reclassifica com motivo).
- Duplicidade bloqueada por nome de versão (no produto) e por conteúdo (no repositório inteiro). Para publicar assim mesmo, é preciso marcar **Duplicidade com ressalva** e escrever uma observação de pelo menos 20 caracteres.
- Uma versão publicada não pode ser alterada. Só o Admin pode descontiná-la, sempre com um motivo.
- Release notes estruturado (Novidades, Correções, Problemas conhecidos, Compatibilidade, Observações), obrigatório nas categorias SO e SDK.
- Cada usuário escolhe as categorias que acompanha e é avisado no app e no Windows quando há publicação ou descontinuação.

## Comandos

```bash
./gradlew test                                   # todos os testes
FILEZIRE_PORT=18080 ./gradlew :server:runDev     # servidor local (admin / admin-dev-123)
./gradlew :client:run                            # cliente
./gradlew :client:packageMsi                     # instalador do FileZire (usuários)
./gradlew :host:run                              # FileZire Servidor (servidor num PC Windows)
./gradlew :host:packageMsi                       # instalador do FileZire Servidor
docker build -t filezire-server .                # imagem do servidor
```

## FileZire Servidor (servidor no seu PC)

Enquanto o PC estiver ligado, o FileZire fica acessível de qualquer rede:

1. Instale o `FileZire Servidor` (MSI, sem administrador). Ele guarda o banco em `%LOCALAPPDATA%\FileZire Servidor Dados` (separado da pasta de instalação, que o MSI substitui) e os arquivos na pasta escolhida em **Arquivos** (pode ser uma pasta do OneDrive/SharePoint).
2. Instale o [Tailscale](https://tailscale.com/download/windows) **só neste PC** e entre com uma conta Microsoft ou Google. Na primeira vez o painel pede para **liberar o Funnel** na conta (um clique no navegador).
3. O painel mostra o endereço `https://<pc>.<tailnet>.ts.net` com o selo **respondendo**. Passe esse endereço aos usuários: eles instalam só o FileZire e informam o endereço na primeira tela.
4. Para um endereço mais fácil, use **Trocar nome do endereço…** (ex.: `filezire` → `https://filezire.<tailnet>.ts.net`). O painel troca o nome do PC no Tailscale e religa o Funnel no novo endereço; quem já usava o antigo precisa informar o novo no FileZire.

O painel mostra: online/desligado (também na cor do ícone da bandeja), conectados, envios e downloads em andamento, espaço livre e o registro. Fechar a janela mantém o servidor ligado; **Sair** pelo ícone da bandeja desliga. Opções: iniciar com o Windows, impedir a suspensão do PC enquanto online, acesso pela rede local, porta, e **Redefinir senha de um usuário** (acesso de emergência, inclusive do admin).

Implantação, variáveis de ambiente, TLS, backup e instalação do cliente: [docs/implantacao.md](docs/implantacao.md).
Especificação: [docs/superpowers/specs/2026-12-08-filezire-design.md](docs/superpowers/specs/2026-12-08-filezire-design.md).
