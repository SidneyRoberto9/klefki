# Política de segurança

## Como reportar uma vulnerabilidade

Não abra uma issue pública. Use um relatório privado do GitHub: na página do repositório, vá em `Security` e clique em `Report a vulnerability` (Security Advisory privado). Descreva o problema, os passos para reproduzir e o impacto que você enxerga.

## Escopo

Estão no escopo:

- o app Android (`androidApp/` e `shared/`);
- a extensão de navegador (`extension/`);
- o relay (`relay/`), inclusive a instância publicada;
- o protocolo (`protocol/`): criptografia, pareamento e troca de mensagens.

Fora do escopo: vulnerabilidades em dependências de terceiros sem impacto demonstrável no Klefki, e ataques que exigem um dispositivo já totalmente comprometido.
