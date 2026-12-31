# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · Português (Brasil) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Um aplicativo root para diagnosticar falhas intermitentes na inicialização do Rain. Ele tenta novamente uma única vez a busca de recursos caso o Android não os retorne na abertura e recupera memória enquanto o Rain está ocioso em segundo plano.

## Requisitos

- Android 16 (API 36) ou superior, apenas `arm64-v8a` (incluindo Android 17 QPR2+). Requer acesso root no perfil principal do Android. Não há limite superior fixo de SDK.
- Rain (`dev.raincord.app`) com módulo LSPatch embutido. O aplicativo utiliza o APK instalado para identificar e verificar o módulo embutido e seu cache correspondente, sem depender de uma versão específica do Rain ou hash fixo de APK.

**Não ative a injeção do Vector para o Rain.** Este aplicativo usa o LSPatch integrado ao Rain. Executar ambos juntos causou falhas nativas repetíveis na inicialização em testes em dispositivo.

## Instalação e atualizações

Instale ou atualize o APK assinado em [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) ou pelo [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager). O APK não inclui o Rain nem seu módulo.

1. Abra o Rain uma vez para criar o cache do módulo embutido.
2. Abra o Rain Compatibility Tools e ative **Recuperar recursos ausentes**, concedendo acesso root quando solicitado.
3. A recuperação entra em vigor na próxima abertura natural do Rain. Não é necessário forçar a parada do Rain nem reiniciar o dispositivo.

**Após atualizar o Rain Compatibility Tools**, abra-o uma vez. Se a recuperação estiver ativa e os hooks instalados forem de uma versão anterior, o aplicativo tentará aplicar os mais recentes. Se falhar, toque em **Tentar novamente** ou reabra o app.

**Antes de desinstalar o Rain Compatibility Tools**, desative a recuperação ou limpe o cache do Rain. Desativar a recuperação restaura o cache original do módulo a partir do APK instalado do Rain na próxima abertura natural.

Limpar o cache do Rain remove os hooks; para continuar usando, abra o Rain uma vez e reaplique a recuperação.

## Proteção contra falhas

Se detectar **três falhas de inicialização do Rain em até dois minutos**, o aplicativo pausa automaticamente os hooks de recuperação de recursos e limpeza de memória para que o Rain possa iniciar sem eles. A checagem de `ApplicationExitInfo` evita contar encerramentos normais como falhas.

- **Redefinir manualmente** — Quando a tela principal mostrar **Pausado pela proteção contra falhas**, toque em **Redefinir proteção contra falhas**. A liberação entra em vigor na próxima abertura natural do Rain; se apenas a solicitação foi salva, o status pausado permanece até que o Rain a leia.
- **Redefinição automática** — Os hooks também são reativados ao detectar atualização deste módulo, do Rain ou mudança na impressão digital da compilação do sistema (`Build.FINGERPRINT`).

## Escopo da recuperação e limpeza de memória

- **Recuperação de recursos na inicialização** — Repete **o mesmo método uma única vez com os mesmos argumentos** somente quando o Android retorna `null` para `Resources` ao criar o `Context` de uma Activity. Nunca altera resultados válidos, não trata exceções como sucesso e não substitui por `Resources` do sistema.
- **Limpeza de memória em segundo plano** — Oito segundos após o Rain ir para segundo plano, verifica se não há telas nem janelas visíveis e, somente nesse caso, tenta reduzir caches de GPU e devolver memória nativa não usada do Scudo ao sistema, preservando chamadas, conexões e estado de rolagem.

## Diagnóstico e privacidade

**Ver diagnóstico** exibe até as 30 entradas mais recentes do log atual. O diretório privado `files/raincompat/` do Rain mantém dois logs rotativos (atual e anterior) de cerca de 32 KB cada.

- Registra fases de inicialização, resultados da nova tentativa de recursos, limpeza de memória em segundo plano e ativações (`crash_guard_blocked`) ou redefinições (`crash_guard_reset`) da proteção contra falhas, com carimbo de data/hora e PID.
- Também armazena motivo de saída, código de status, data/hora e PID registrados pelo Android para processos anteriores do Rain.
- Não armazena mensagens, tokens, conteúdo de tela, áudio ou rastreamentos de pilha.

## Idiomas suportados

O aplicativo suporta todos os 10 idiomas e se integra às configurações de idioma por aplicativo do Android 13+ (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## Aparência e visualizador de licenças

- **Material You** — Usa Material 3 (DayNight). Em dispositivos compatíveis, o Material You (Dynamic Color) acompanha o papel de parede por padrão e pode ser alternado na tela principal; desativado ou sem suporte, usa o tema azul padrão.
- **Licenças de código aberto** — Lista em tela cheia separando o aplicativo e suas bibliotecas, com busca por nome, licença ou ID, alternância entre **Texto da licença** e **Avisos** e cópia do texto exibido.

## O que muda no Rain

O aplicativo adiciona um pequeno hook Kotlin ao cache de módulo extraído do Rain em `cache/lspatch/dev.raincord.xposed/`. Ao aplicar a recuperação, resolve dinamicamente os alvos de hook do framework Android por recurso, armazena o resultado de forma persistente no dispositivo e o embute na carga útil.

Antes de substituir o cache com renomeação atômica, verifica a integridade do APK do Rain, do módulo embutido e do cache atual, bem como a propriedade do cache, sem nunca sobrescrever modificações desconhecidas.

O APK instalado do Rain, credenciais de login, mensagens e serviços do sistema permanecem intactos; nenhum serviço residente ou sondagem periódica é adicionado.

## Limitações

- A falha intermitente original não ocorre em toda abertura; a redução de longo prazo na taxa de falhas não foi confirmada.
- Falhas nativas de LSPatch / ART observadas anteriormente ficam fora do escopo desta tentativa de recursos em Java.
- Não é possível garantir funcionamento em todos os dispositivos, atualizações de sistema ou versões do Rain.

## APK de lançamento e configurações de build

- **Configurações de SDK** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **Tamanho do APK** — NDK e CMake direcionam apenas `arm64-v8a`; apenas os 10 idiomas suportados (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`) são mantidos; R8 reduz código e recursos e exclui metadados desnecessários.
- **JNI** — Bibliotecas JNI são armazenadas sem compressão (`useLegacyPackaging = false`) para carregamento direto pelo processo do Rain.

## Licença e desenvolvimento

Este aplicativo é distribuído sob a [MIT License](../LICENSE).

[Documentação do desenvolvedor](development.md) · [Notas de validação](validation.md) · [Ambiente de build](build-environment.md)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
