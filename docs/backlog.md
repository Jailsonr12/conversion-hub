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
