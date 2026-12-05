# SYNEX MUSIC Downloads

Site estático em `downloads/`, publicado pelo workflow `.github/workflows/deploy-downloads.yml`.

## Catálogo compartilhado

1. Use somente arquivos de áudio que você criou, que sejam de domínio público ou que você tenha autorização para compartilhar.
2. No repositório, crie `downloads/audio/` e envie os arquivos MP3/M4A/OGG/WAV/AAC por **Add file → Upload files**.
3. No site, abra **Área do administrador** e cadastre o título, artista e o caminho relativo, por exemplo `./audio/minha-musica.mp3`.
4. Clique em **Exportar catalog.json**.
5. No GitHub, substitua `downloads/catalog.json` pelo arquivo exportado e faça commit.
6. Aguarde o workflow do Pages terminar; depois todos os visitantes verão a lista e poderão acessar os arquivos.

O formulário guarda rascunhos somente no navegador atual. O arquivo `catalog.json` precisa ser publicado no GitHub para compartilhar a lista. O áudio também precisa ser enviado para `downloads/audio/` ou estar hospedado em uma URL HTTPS direta. Para manter o repositório leve, prefira arquivos pequenos; GitHub não é um serviço de streaming.

## Publicação

No GitHub, abra **Settings → Pages** e escolha **GitHub Actions** como fonte. O workflow publica o conteúdo de `downloads/` quando essa pasta muda.

## Privacidade

GitHub Pages em repositório público não oferece controle de acesso privado por link. Qualquer pessoa que descobrir o endereço pode abrir o site. Não coloque músicas ou arquivos privados nesse site sem configurar antes uma hospedagem com autenticação e permissões reais.

## Limites atuais

- Reproduz e baixa arquivos de áudio por URL direta.
- Catálogo é compartilhado depois de publicar o arquivo `catalog.json`.
- Não há login, convite, banco de dados ou sincronização automática entre aparelhos.
- O modo offline do site guarda a interface; para ouvir offline, o arquivo de áudio precisa ser baixado no aparelho.
