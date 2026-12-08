# FileZire

Repositório de arquivos técnicos (imagens de SO, SDKs, manuais, release notes) com controle de versões, bloqueio de duplicidade e notificações no Windows.

- **Servidor** (`server/`): API Ktor + PostgreSQL + armazenamento por conteúdo (SHA-256). Envios em partes, retomáveis e verificados; downloads com `Range`.
- **Cliente** (`client/`): app Windows (Compose Desktop) com fila de transferências retomável, ícone na bandeja e avisos nativos.
- **Compartilhado** (`shared/`): DTOs, códigos de erro e regras de versão.

## Regras principais

- Três perfis: **Admin** (usuários, catálogo, descontinuação, correção de release notes com histórico), **Publicador** (envia e publica) e **Leitor**.
- Duplicidade bloqueada por número de versão (no produto) e por conteúdo (no repositório inteiro). Para publicar assim mesmo, é preciso marcar **Duplicidade com ressalva** e escrever uma observação de pelo menos 20 caracteres.
- Uma versão publicada não pode ser alterada. Só o Admin pode descontiná-la, sempre com um motivo.
- Release notes estruturado (Novidades, Correções, Problemas conhecidos, Compatibilidade, Observações), obrigatório nas categorias SO e SDK.
- Cada usuário escolhe as categorias que acompanha e é avisado no app e no Windows quando há publicação ou descontinuação.

## Comandos

```bash
./gradlew test                                   # todos os testes
FILEZIRE_PORT=18080 ./gradlew :server:runDev     # servidor local (admin / admin-dev-123)
./gradlew :client:run                            # cliente
./gradlew :client:packageMsi                     # instalador Windows
docker build -t filezire-server .                # imagem do servidor
```

Implantação, variáveis de ambiente, TLS, backup e instalação do cliente: [docs/implantacao.md](docs/implantacao.md).
Especificação: [docs/superpowers/specs/2026-12-08-filezire-design.md](docs/superpowers/specs/2026-12-08-filezire-design.md).
