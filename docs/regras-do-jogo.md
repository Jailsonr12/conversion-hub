# Regras do jogo — Meta CAPI e webhooks

> Resumo do estudo de 28/11/2026. O detalhe, com fontes, está em
> `estudo-integracoes.md`. Leia isto antes de mexer em qualquer coisa que
> recebe webhook ou fala com a Meta.

## 1. O leilão
- O Meta escolhe o anúncio somando: o lance, a **chance estimada de a pessoa comprar** e a qualidade do anúncio.
- Ele aprende a chance olhando quem **já comprou**. Sem a venda informada, ele chuta.
- **Regra:** quem manda dado melhor paga menos por venda. É isso que o serviço vende.

## 2. O evento
Cada evento é **uma ação** de uma pessoa.

| Campo | Pergunta |
|---|---|
| `event_name` | O quê? `Purchase` = pagou. `Lead` = demonstrou interesse, sem pagar. |
| `event_time` | Quando? Unix timestamp em **segundos**. |
| `action_source` | Onde? `website` para checkout. |
| `user_data` | Quem? (seção 3) |
| `custom_data` | Quanto? `value` e `currency`. |

Um resumo de várias ações ("gastou R$ 2.000 no ano") **não** é evento.

## 3. O match
- O Meta procura a conta que bate com o `user_data`: `em`, `ph`, `fn`, `ln`, `ct`...
- Um dado certo já basta. Vários dados aumentam a certeza e a nota **Event Match Quality** (0 a 10).
- Dado correto que não bate com nenhuma conta (ex.: e-mail do trabalho) não acha ninguém.

## 4. A deduplicação
- Dois eventos com o **mesmo `event_name` e o mesmo `event_id`** viram **1 venda**, mesmo vindo do pixel e da CAPI.
- O Meta **não** olha a pessoa nem o valor. Só o código.
  - Mesma pessoa, dois pedidos, dois `event_id` → 2 vendas.
- Formato deste projeto: `event_id = "{source}:{transaction}:{tipo}"`, ex.: `hotmart:HP123:purchase`.

## 5. Os limites
### 5a. Hash
- SHA-256 em hex, em todo dado de cliente (exceto IP, user agent, `fbc`, `fbp`).
- **Normalize antes**: o hash compara letra por letra.
  - `em`: trim + minúsculas. `  JOAO@hotmail.com` → `joao@hotmail.com`
  - `ph`: só dígitos, com DDI. `(51) 99999-8888` → `5551999998888`

### 5b. Prazo
- `event_time` com mais de **7 dias** é recusado. Se um evento do lote passar, a requisição **inteira** cai.
- O retry desiste antes dos 7 dias e marca `EXPIRED`.

### 5c. LGPD
- E-mail e telefone continuam **dado pessoal depois do hash** (quem tem o e-mail gera o mesmo hash).
- Nunca gravar dado pessoal aberto: nem no banco, nem no log, nem em mensagem de erro, nem em fixture de teste.
- A loja é a **controladora**; o conversion-hub é o **operador**.

## 6. O webhook (Hotmart)
- Webhook = a Hotmart faz um POST no nosso endpoint. (WebSocket é outra coisa: conexão aberta contínua.)
- **Autenticidade:** header `X-HOTMART-HOTTOK`. Errado ou ausente → **401**, não grava.
- **Responder rápido:** se o endpoint responde erro, a Hotmart **desativa o webhook sozinha**.
  - Por isso: confere, grava, responde **200** na hora. A CAPI fica com um job separado.
  - CAPI fora do ar não é problema do endpoint: o evento já está gravado.
- **Cópias:** a mesma venda pode chegar duas vezes. O banco barra pela `UNIQUE (source, source_event_key)` e soma em `received_count`.
