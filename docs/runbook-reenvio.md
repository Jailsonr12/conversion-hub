# Runbook: health DOWN e reenvio de FAILED

**Quando usar:** o `/actuator/health` respondeu `DOWN`. Ou apareceu no log
`virou FAILED, investigar e reenviar`.

**Prazo:** a Meta só aceita venda com até 7 dias. O job expira com **6 dias**
(E3). Uma venda com 5 dias já está perto do limite: comece por ela.

```mermaid
flowchart TD
    A[health DOWN] --> B[Passo 1: abrir o banco]
    B --> C[Passo 2: listar]
    C --> D{O que apareceu?}
    D -- FAILED --> E[Passo 3: ler last_error]
    D -- PENDING atrasado --> F[Passo 5: job ou token]
    E --> G[Passo 4: corrigir a causa]
    G --> H[Passo 6: reenviar]
    F --> I[Passo 7: conferir]
    H --> I
```

O fluxo começa no `DOWN`, separa as duas causas e termina sempre na conferência.

## Passo 1 · Abrir o banco

Local:

```bash
docker compose exec postgres psql -U hub conversion_hub
```

Em produção, use o `psql` do servidor. Nunca copie o `payload` para fora do
banco: ele tem os hashes do comprador.

## Passo 2 · Listar o que segura o DOWN

```sql
-- passo 2: listar
SELECT id, external_event_id, status, attempts, event_time,
       now() - event_time AS idade, last_error
FROM inbound_event
WHERE status = 'FAILED'
   OR (status = 'PENDING' AND next_attempt_at <= now() - interval '1 hour')
ORDER BY event_time;
```

- Só linha `FAILED`: siga para o passo 3.
- Só linha `PENDING`: siga para o passo 5.
- As duas: faça o passo 5 primeiro. Com o job parado, reenviar não adianta.

## Passo 3 · Ler o `last_error` (só FAILED)

Procure o `code` e o `subcode` no texto do `last_error` e ache a linha:

| No `last_error` | O que é | Causa provável |
|---|---|---|
| `code=100 subcode=2804019` | Falta um campo obrigatório | Mudança no nosso mapper, ou na Meta. O fim da mensagem diz qual campo |
| `code=100 subcode=2804003` | Evento velho demais | Não tem conserto. Vai virar `EXPIRED` sozinho |
| `code=100`, outro subcode | Campo com formato errado | Mesmo caminho do 2804019: leia a mensagem |
| `HTTP 5xx` ou `sem resposta da Meta` | A Meta ficou fora 15 h seguidas | Confira o status da Meta. Em geral só reenviar resolve |
| Nada disso | Caso novo | Abra chamado na Meta com o `fbtrace` do `last_error` |

O `fbtrace` é o número do pedido na Meta. Pode ir para o chamado: ele não
identifica o comprador.

## Passo 4 · Corrigir a causa

- Erro no nosso código: corrija, rode `./mvnw test` e publique **antes** do passo 6.
- A Meta mudou um campo: registre em `docs/estudo-integracoes.md` o que mudou.
- Reenviar sem corrigir faz a venda voltar para `FAILED` no primeiro envio.

## Passo 5 · PENDING atrasado (job parado ou token)

Procure no log do dia, nesta ordem:

1. `a Meta recusou o token ou a permissão`: o token venceu ou perdeu a permissão.
   O **cliente** gera um token novo no portfólio dele. Troque `META_ACCESS_TOKEN`
   e reinicie. As vendas saem sozinhas: o token ruim não gasta tentativa.
2. Nenhuma linha `job meta:` há mais de 1 h: o job está desligado.
   Confira se `hub.meta.job.enabled` não está `false` em produção.

## Passo 6 · Reenviar (só FAILED, depois do passo 4)

```sql
-- passo 6: reenviar
UPDATE inbound_event
SET status = 'PENDING', attempts = 0, next_attempt_at = now()
WHERE status = 'FAILED'
  AND event_time > now() - interval '6 days';
```

- O `psql` responde `UPDATE n`. O `n` deve bater com os `FAILED` do passo 2.
- O `last_error` fica como histórico. Ele some quando a venda vira `SENT`.
- `FAILED` com mais de 6 dias fica de fora: a Meta já não aceita.

O job pega as vendas na próxima rodada, em até 1 minuto.

## Passo 7 · Conferir

```sql
-- passo 7: conferir
SELECT status, count(*) FROM inbound_event
WHERE event_time > now() - interval '7 days'
GROUP BY status;
```

- Nenhum `FAILED` e nenhum `PENDING` atrasado: o health volta para `UP`.
- Voltou `FAILED`? A causa não foi corrigida: volte ao passo 3.

O bloco do passo 6 é executado pelo `MetaDeliveryJobTest`. Se você mudar o SQL
daqui, o teste roda a versão nova.
