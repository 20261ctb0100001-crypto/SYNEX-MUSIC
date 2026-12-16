# Play Music

Aplicativo Android para organizar e reproduzir músicas que você já possui no celular.

## Recursos
- Ícone simples: fundo preto com símbolo musical branco centralizado.
- Importar várias músicas ou uma pasta inteira do aparelho.
- Copiar os arquivos para a pasta pública `Music/PLAY-MUSIC`, mantendo-os no dispositivo mesmo se o arquivo original for movido.
- Reprodução local com AndroidX Media3 / ExoPlayer.
- Reprodução em segundo plano com MediaSession e controles na notificação.
- Leitura de título, artista, álbum e capa incorporados ao arquivo.
- Busca na biblioteca.
- Favoritos persistentes.
- Navegação entre início, busca, curtidas e biblioteca.
- Player com play/pause, anterior/próxima faixa, progresso, aleatório e repetição.

## Privacidade e armazenamento
O aplicativo não envia suas músicas para um servidor. Os arquivos importados são copiados para o armazenamento de mídia do próprio Android e a biblioteca é restaurada pelo aplicativo. Para manter suas músicas permanentemente, não exclua a pasta `Music/PLAY-MUSIC` do aparelho.

## Gerar o APK
1. Abra a aba **Actions** deste repositório.
2. Selecione **Build Play Music APK**.
3. Execute o workflow ou aguarde a execução automática após um push.
4. Baixe o artefato `Play-Music-debug` da execução concluída.

## Limitações desta versão
- O app reproduz arquivos locais importados; não inclui catálogo comercial de streaming.
- Playlists personalizadas e edição de metadados ainda serão ampliadas em versões futuras.
- A instalação do APK de depuração é para testes; uma publicação oficial exige assinatura de release.
