# Leitor de Notícias

Aplicativo Android livre (licença MIT) para ler notícias de qualquer site:
cole o endereço, leia dentro do aplicativo, ouça em voz alta, resuma,
favorite, guarde para ler depois e compartilhe. As notícias mostram imagem
na lista, no destaque e na leitura; no final de cada notícia fica a fonte
com link para o site original. Atualização automática
com notificações, modo escuro e OPML. Sem conta, sem anúncios, sem
rastreamento e sem bibliotecas proprietárias — Java puro.

Compilar: `./build-apk.sh` (JDK 17 + Android SDK 34) ou Gradle.

## Versão 3.3.0 (23/12/2026)

- Atualização só em segundo plano: nunca interrompe, fecha ou troca a
  notícia que está sendo lida; as notícias novas aparecem ao fechar a
  notícia aberta, e a atualização só mexe em notícias não lidas e não
  começadas.
- Abrir uma notícia não marca mais como lida: ela entra em "Continuar
  lendo", com a porcentagem de onde parou e botão Continuar que reabre no
  ponto exato. Só sai de lá quando ele confirma em "Terminei de ler"
  (com confirmação); "Continuar depois" guarda sem marcar lida, e uma
  notícia já lida pode voltar para Continuar lendo.

## Versão 3.2.0 (23/12/2026)

- Sites sem feed: ao adicionar pelo endereço, o aplicativo já puxa todas as
  notícias direto do site. Em sites WordPress (como o Mais Fé), usa a API do
  próprio site (`?rest_route=/wp/v2/posts`), até 500 notícias mais recentes,
  com resumo, foto e horário real de publicação. Sem API, lê as páginas do
  site seguindo a paginação.
- Atualização automática sem esperar: ao abrir/voltar ao aplicativo, a cada
  30 minutos com ele aberto e a cada 30 minutos em segundo plano (com aviso
  de notícias novas), com nova tentativa quando um site falha.
- Ordem em todas as listas: notícias não lidas em cima (mais nova primeiro)
  e já lidas no fim da fila.
- Lista com botão "Mostrar mais notícias" e espaço para até 8.000 notícias
  guardadas, preservando lidas, favoritas e salvas na atualização por cima
  da versão anterior (mesmo pacote e mesma assinatura).
