# Klefki

Klefki is a self-hosted TOTP authenticator for Android with a browser extension that fills the code on your PC; the interface is in Brazilian Portuguese.

O Klefki é um autenticador TOTP sem dependência de nuvem. Os códigos ficam só no celular, e a extensão preenche o campo de código na página do PC depois que você aprova no celular.

## Instalação

Baixe os arquivos na página de Releases do GitHub deste repositório.

- **Celular (Android):** instale o APK. Há um APK por arquitetura (ABI); a maioria dos aparelhos usa o `arm64-v8a`. O `armeabi-v7a` serve para aparelhos de 32 bits e o `x86_64` é só para emulador.
- **Extensão (Chrome, Edge, Firefox):** baixe o zip da extensão e descompacte.
  - Chrome e Edge: abra `chrome://extensions` (`edge://extensions` no Edge), ative o modo do desenvolvedor, clique em "Carregar sem compactação" e escolha a pasta descompactada.
  - Firefox: abra `about:debugging#/runtime/this-firefox` e use "Carregar extensão temporária"; escolha o `manifest.json` da pasta do Firefox. A extensão temporária some ao fechar o navegador.

## Como funciona e segurança

Você pareia o celular com o navegador lendo um QR code. Quando uma página pede o código, a extensão envia um pedido ao celular, você aprova lá e o código volta para a extensão, que preenche o campo.

- Os dois lados conversam por um relay que só guarda blobs cifrados de ponta a ponta por 60 s. Ele nunca vê o conteúdo, e não registra corpos nem canais.
- O envio automático só acontece depois de uma confirmação explícita para cada computador e cada origem (site).
- A chave privada da extensão não é exportável (non-extractable).
- Os backups são cifrados.
- O esquema é ECDH P-256, HKDF-SHA256 e AES-256-GCM. Os detalhes e os vetores de teste estão em [protocol/README.md](protocol/README.md).

Para reportar uma vulnerabilidade, veja [SECURITY.md](SECURITY.md).

## Estrutura do repositório

| Pasta | Conteúdo |
|---|---|
| `shared/` | Lógica compartilhada em Kotlin Multiplatform e Compose Multiplatform. |
| `androidApp/` | App Android. O iOS está planejado, mas ainda não foi feito. |
| `extension/` | Extensão MV3 para Chrome, Edge e Firefox, em TypeScript com esbuild. |
| `relay/` | Relay em Node que guarda blobs cifrados com TTL de 60 s. |
| `protocol/` | Especificação do protocolo e `vectors.json`. |
| `brand/` | Kit do logotipo, gerado por `brand/logo/build.py`. |
| `docs/superpowers/` | Specs e planos de desenvolvimento. |
| `DESIGN.md` | Brief de design. |

## Compilar do código-fonte

```bash
# App Android
./gradlew :androidApp:assembleRelease

# Extensão
cd extension && npm ci && npm test && npm run build

# Relay
cd relay && npm test
```

## Licença

AGPL-3.0-or-later; veja o arquivo [LICENSE](LICENSE). Na prática: quem distribuir ou rodar uma versão modificada como serviço precisa publicar o código-fonte dela sob a mesma licença.

Klefki é um nome de Pokémon, marca da Nintendo/Game Freak; este projeto não tem relação com elas.
