# Leitor de Notícias

<p align="center">
  <img src="fastlane/metadata/android/pt-BR/images/icon.png" alt="Ícone do Leitor de Notícias" width="160">
</p>

<p align="center">
  <strong>Suas notícias de qualquer site, em um só aplicativo Android livre.</strong>
</p>

O **Leitor de Notícias** é um aplicativo Android gratuito e de código aberto
(licença MIT) para acompanhar notícias dos sites que você escolher. Cole o
endereço de qualquer site — com ou sem feed RSS — e leia as notícias dentro
do próprio aplicativo, com imagem, texto completo, leitura em voz alta,
resumo, favoritos e compartilhamento.

Sem conta, sem anúncios, sem rastreamento e sem bibliotecas proprietárias.
É Java puro, feito para funcionar em aparelhos variados, do Android 5.0
para cima.

## Imagens do aplicativo

<p align="center">
  <img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/1.png" alt="Tela inicial do Leitor de Notícias" width="240">
  <img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/2.png" alt="Tela Meus sites no modo escuro" width="240">
  <img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/3.png" alt="Lista de notícias com imagens" width="240">
</p>

## Para que serve

- Acompanhar vários sites de notícias em um único lugar.
- Ler a notícia completa sem sair do aplicativo.
- Ouvir a notícia em voz alta, em português.
- Ver a imagem de cada notícia na lista, no destaque e na leitura.
- Saber de onde a notícia veio: no final de cada notícia fica a **fonte**,
  com o nome do site e o link para abrir a notícia original.
- Receber aviso quando chegarem notícias novas dos seus sites.

## Como funciona

1. **Instale e abra o aplicativo.** Na primeira abertura, uma tela de
   apresentação explica as funções e pergunta se você quer ativar as
   notificações de notícias. Ativando ou não, você entra direto no
   aplicativo, sem precisar clicar em mais nada.
2. **Ele começa vazio.** Nenhum site e nenhuma notícia vêm colocados:
   quem escolhe os sites é você.
3. **Adicione um site.** Cole o endereço de qualquer site na aba
   **Adicionar** ou toque em uma sugestão. Enquanto ele busca, aparece o
   aviso **“Adicionando site…”**. O aplicativo encontra o feed RSS/Atom
   sozinho e, quando o site não tem feed, lê as manchetes direto da
   página.
4. **Leia suas notícias.** Na aba **Notícias** ficam o destaque, a lista
   com imagens, a busca e os filtros por site. Toque em uma notícia para
   ler o texto completo, ouvir em voz alta, ver o resumo, favoritar,
   guardar para ler depois ou compartilhar.
5. **Gerencie em Meus sites.** Cada site tem cartão próprio com
   **Ver notícias**, **Atualizar**, **Marcar lidas**, **Editar** e
   **Remover**, além de importar e exportar a lista em OPML.
6. **Atualização automática.** As notícias são atualizadas a cada
   6 horas e também ao abrir o aplicativo. Quando chegam notícias novas,
   você recebe uma notificação.

## Funções

- Qualquer site: feed RSS/Atom descoberto automaticamente ou manchetes
  lidas da página (funciona até em sites sem feed).
- Imagem em cada notícia: lista, destaque e tela de leitura.
- Fonte no final da notícia, com link para o site original.
- Leitura em voz alta em português, com pausar, continuar e parar.
- Resumo da notícia feito no próprio aparelho.
- Favoritar, ler depois, compartilhar e buscar.
- Modo escuro e modo claro, seguindo o aparelho ou pela sua escolha.
- Tamanho da letra ajustável na leitura.
- Notificações de notícias novas (opcional).
- Importar e exportar sites em OPML.
- Começa vazio: nenhum site pré-colocado.

## Privacidade

- Sem conta e sem cadastro.
- Sem anúncios e sem rastreamento.
- Sem Firebase, sem Google Play Services e sem bibliotecas proprietárias.
- Seus sites e notícias ficam guardados no seu aparelho.

## Versão

- **3.1.0** (versionCode 8)
- Android 5.0 ou mais novo
- Licença: [MIT](LICENSE)

## Compilar a partir do código

Com JDK 17 e Android SDK 34:

```bash
./build-apk.sh
```

Isso gera o arquivo `LeitorDeNoticias-3.1.0.apk`. Também é possível
compilar com Gradle a partir da pasta `app`.

O ícone e as capturas de tela são gerados por
`tools/generate_assets.py` (Python + Pillow).

## F-Droid

O manifesto preparado para o pedido ao F-Droid está em
[`docs/br.com.leaozinho01.leitornoticias.yml`](docs/br.com.leaozinho01.leitornoticias.yml),
com os dados do pedido em [`docs/f-droid-pedido.md`](docs/f-droid-pedido.md).
Os metadados da loja (título, descrições, capturas e changelog) ficam em
`fastlane/metadata/android/pt-BR/`.
