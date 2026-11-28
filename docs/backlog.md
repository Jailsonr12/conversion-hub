# Backlog — depois do MVP

> Ideias decididas para depois. A ordem geral pós-MVP está em `decisoes.md`
> (alertas → relatório → multi-cliente → CRM → Google → Shopify).
> Cada item: o problema, a ideia, o custo e quando puxar.

## B1 · Reprocessar evento com campo que mudou (D7)

- **Problema:** se a Hotmart renomear um campo (ex.: `email` → `buyer_email`),
  o record ignora o campo novo e o valor vem `null`, **sem erro**. A venda vai
  para a Meta sem match, ou nem vai. O aviso do T4 mostra que aconteceu, mas o
  dado já se perdeu.
- **Ideia (28/11/2026):** guardar o JSON original **criptografado**, numa coluna
  separada, e **apagar depois de 7 dias** — depois disso a Meta recusa o evento,
  então reprocessar não serve mais. Com o JSON guardado, corrige-se o record e
  reprocessa-se o que chegou no intervalo.
- **Custo:**
  - chave de criptografia (variável de ambiente, rotação);
  - job de limpeza dos 7 dias;
  - registro na LGPD: é dado pessoal aberto, mesmo que por pouco tempo e cifrado;
  - comando/endpoint interno para reprocessar.
- **Puxar quando:** o primeiro cliente real estiver rodando, ou na primeira
  vez que o aviso do T4 disparar.

## B2 · Origem da venda para dashboard

- **Problema:** o gestor de tráfego quer saber **qual campanha vendeu**. Hoje o
  payload gravado não guarda a origem.
- **Ideia (28/11/2026):** acrescentar à lista de permitidos do `HotmartSource`
  os campos de origem, que não são dado pessoal:
  - `data.purchase.offer.metadata.source` / `campaign` / `variant`
  - `data.purchase.sckPaymentLink`
  - `src` e `sck` (UTMs do checkout) — **[a confirmar]**: não vieram no webhook
    de teste; conferir numa venda real.
  Depois, um dashboard (vendas e reembolsos por campanha e por produto).
- **Custo:** baixo para gravar (records + lista de permitidos + teste); o
  dashboard é um produto à parte.
- **Puxar quando:** depois do MVP, junto do "relatório mensal" da ordem do
  `decisoes.md`.

## B3 · WhatsApp do comprador como telefone de reserva

- **Problema:** se a compra vier sem o telefone do checkout, o match na Meta
  perde um dado.
- **Ideia (28/11/2026):** se a Hotmart passar a mandar um WhatsApp do
  comprador, usá-lo **só com hash**, como `ph`, quando o telefone do checkout
  faltar. **Nunca guardar aberto:** o conversion-hub é operador (LGPD), e a
  Hotmart e o CRM da loja já guardam o contato.
- **Puxar quando:** o campo aparecer num webhook real.

## B4 · Alerta no celular (Telegram)

- **Problema:** no MVP, o alerta de `FAILED` é um log `ERROR` e o
  `/actuator/health` em `DOWN` (E11 do `plano-job-capi.md`). Alguém precisa
  olhar, ou um monitor externo precisa consultar.
- **Ideia (28/11/2026):** mandar o alerta para o Telegram, reaproveitando o
  bot do Jajá Money. Só contagens e chaves, nunca dado pessoal.
- **Puxar quando:** junto de "alertas", o primeiro item pós-MVP do
  `decisoes.md`. Antes do primeiro cliente real.

