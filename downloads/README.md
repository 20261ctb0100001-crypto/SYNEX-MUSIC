# SYNEX MUSIC Downloads

Site estático em `downloads/`, publicado pelo workflow `.github/workflows/deploy-downloads.yml`.

## Catálogo compartilhado

1. Hospede apenas arquivos de áudio que você tem autorização para disponibilizar, em um endereço HTTPS direto.
2. No site, use **Área do administrador** para cadastrar título, artista, URL do áudio e capa.
3. Clique em **Exportar catalog.json**.
4. Substitua `downloads/catalog.json` pelo arquivo exportado e envie o commit ao GitHub.
5. Depois do deploy, os visitantes verão o catálogo atualizado.

O formulário de administração guarda rascunhos somente no navegador atual. A publicação do `catalog.json` é o que compartilha a lista com os visitantes. Os arquivos de áudio ficam hospedados no endereço HTTPS informado, não no GitHub.

## Publicação

No GitHub, abra **Settings → Pages** e escolha **GitHub Actions** como fonte. O workflow publica o conteúdo de `downloads/` quando essa pasta muda.

## Privacidade

GitHub Pages em repositório público não oferece controle de acesso privado por link. Qualquer pessoa que descobrir o endereço pode abrir o site. Não coloque músicas ou arquivos privados nesse site sem configurar antes uma hospedagem com autenticação e permissões reais.

## Limites atuais

- Reproduz e baixa arquivos de áudio por URL direta.
- Catálogo é compartilhado depois de publicar o arquivo `catalog.json`.
- Não há login, convite, banco de dados ou sincronização automática entre aparelhos.
- O modo offline do site guarda a interface; para ouvir offline, o arquivo de áudio precisa ser baixado no aparelho.
