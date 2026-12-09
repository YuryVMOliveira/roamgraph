# RoamGraph — Multimodal Travel Optimization Engine

Motor de busca e otimização multimodal (**Voos + Ônibus + Trens**) projetado para encontrar rotas mais baratas combinando aeroportos alternativos e deslocamentos terrestres (*Virtual Interlining* + *Airport Hacking*).

## Problema que resolve

Ferramentas tradicionais de viagem separam o mundo aéreo do terrestre:
- Buscadores de voos ignoram se pegar um ônibus de 3h até outro aeroporto reduz a passagem de R\$ 1.000 para R\$ 300 no total.
- Buscadores terrestres fazem apenas rotas ponto a ponto e não exploram qual aeroporto/região no mapa tem a entrada mais barata.

O **RoamGraph** modela transporte aéreo e terrestre em um único **grafo multimodal dependente do tempo** e calcula a **Fronteira de Pareto** (Custo Total × Tempo Total × Chegada), respeitando folgas mínimas de segurança para *self-transfer*.

## Arquitetura do Motor (Java 21)

- **Índice Espacial 3D (`SpatialIndex`)**: Converte `(lat, lon)` para coordenadas cartesianas ECEF na esfera terrestre e indexa locais/aeroportos em uma **KD-Tree**, permitindo buscas globais por raio ($O(\log N)$) sem distorção de latitude ou problemas na linha internacional de data.
- **Grafo em CSR (`MultimodalGraph`)**: Armazena nós e arestas temporais (voos e conexões terrestres) em **arrays primitivos contíguos** (*Compressed Sparse Row*), evitando sobrecarga de objetos na heap da JVM e melhorando *cache locality*.
- **Otimizador de Pareto (`ParetoRouter`)**: Algoritmo *multi-label* dependente do tempo com poda por dominância `(custo, horário de chegada, duração)` e restrição de *safety buffer* entre pernas independentes.
- **Modos de Busca Suportados**:
  1. **Point-to-Point (`A -> B`)**: Compara rota direta vs. combinações `Terrestre + Voo` ou `Voo + Terrestre`.
  2. **Exploratório (`Origin -> Qualquer País/Região`)**: Ex. *"Estou em Wrocław de 5 a 10 de dezembro, quero algo barato em outro país"* (considerando tanto rotas 100% terrestres quanto multimodais).
  3. **Cheapest Gateway (`Qual aeroporto mais barato para chegar em X`)**: Ex. ranqueia aeroportos num raio de Marselha ou Arica já somando o trecho terrestre final.

## Recursos da Interface Atual

- Janelas de ida configuráveis com início, fim e chegada máxima.
- Janelas de volta para o modo exploratório ida e volta.
- Limites para tempo terrestre, folga mínima antes de voos e orçamento máximo.
- Filtro de transporte: todos, só ônibus, só trem, terrestre ou só voo.
- Seleção de fontes de dados: addons habilitados podem ser incluídos ou excluídos da próxima busca.
- Atualização manual de preços externos pelo checkbox “Atualizar preços externos” ou pelo parâmetro `refresh=true`.
- Ordenação por melhor equilíbrio Pareto, mais barato ou mais rápido.
- Presets dos cenários Berlin -> Madrid, Wroclaw, Marseille e Arica.
- Busca interativa no mapa e seleção de aeroportos próximos por clique.
- O mapa preserva zoom e posição durante buscas por região; o ajuste automático só ocorre ao selecionar uma rota.
- Layout responsivo: painel acima do mapa em celulares e painel lateral em desktops.
- Cancelamento de consultas obsoletas e debounce das buscas automáticas no frontend.
- Medição da latência efetiva do motor Java em cada resposta.
- Cache persistente das buscas por até 5 minutos, com indicador de hits, misses e entradas e botão para limpar o cache. Use `ROAMGRAPH_CACHE_FILE` para escolher outro arquivo; o padrão é `cache/search-cache.txt`. Entradas válidas são restauradas após reiniciar o servidor.

> A data atual padrão continua ancorada nos cenários demonstrativos de dezembro de 2026. Os dados de `SampleData` são fictícios/representativos e precisam ser substituidos por dados comerciais reais antes de uso produtivo.

## Estrutura do Projeto

```text
src/
  main/java/com/roamgraph/
    model/       # Modelos imutáveis (Location, TransportMode, Itinerary)
    spatial/     # Projeção ECEF 3D + KD-Tree para busca por raio e região
    graph/       # Grafo CSR em arrays primitivos
    engine/      # Algoritmo Pareto-optimal dependente do tempo
    api/         # Servidor REST HTTP em Java 21 (com.sun.net.httpserver)
    data/        # Dataset realista (Europa + América do Sul) para validação
    Main.java    # CLI de demonstração e micro-benchmark
  test/java/com/roamgraph/
    RouterTests.java  # Testes unitários e invariantes do algoritmo
frontend/
  src/
    app/         # Interface Next.js + Tailwind CSS
    components/  # Mapa interativo MapLibre GL (arcos de voo + trechos terrestres)
    lib/         # Cliente tipado da API Java
    types/       # Tipos TypeScript do domínio
```

## API REST

| Endpoint | Uso |
|---|---|
| `GET /api/health` | Estado do grafo e contagem de nós/arestas |
| `GET /api/locations` | Lista de cidades e aeroportos disponíveis |
| `GET /api/search` | Busca ponto a ponto |
| `GET /api/explore` | Exploração e opções de ida e volta |
| `GET /api/gateways` | Aeroportos alternativos por cidade ou coordenada |
| `GET /api/region` | Destinos dentro de um bounding box |
| `GET /api/providers` | Catálogo de addons e estado de configuração |
| `GET /api/providers/amadeus/search` | Ofertas normalizadas de voo da Amadeus |
| `GET /api/providers/gtfs/stops` | Paradas carregadas do feed GTFS |
| `GET /api/providers/gtfs/connections` | Conexões terrestres normalizadas de um feed GTFS |
| `GET /api/cache/stats` | Estatísticas de hits, misses e tamanho do cache |
| `POST /api/cache/clear` | Limpa imediatamente todas as respostas em cache |

Parâmetros compartilhados de data:

- `departStart`: início da janela de partida da ida (ISO-8601 UTC).
- `departEnd`: fim da janela de partida da ida.
- `latestArrive`: chegada máxima permitida na ida.
- `returnStart`, `returnEnd`, `returnLatestArrive`: janela equivalente da volta no modo exploratório.
- `maxGroundMinutes`: tempo máximo acumulado em deslocamento terrestre.
- `minAirportBufferMinutes`: folga mínima exigida antes de um voo.
- `transport`: `ALL`, `BUS`, `TRAIN`, `GROUND` ou `FLIGHT`.
- `preference`: `PARETO`, `CHEAPEST` ou `FASTEST`.
- `maxCostCents`: custo máximo total em centavos. Ex.: `50000` limita a R$500,00.
- `refresh`: use `true` para ignorar o cache Amadeus nesta consulta.

A API valida datas, limites numéricos, raio, coordenadas e bounding boxes. Parâmetros inválidos retornam HTTP `400` com uma mensagem JSON explicativa.

A suíte `RouterTests` também inicia a API em uma porta temporária e verifica healthcheck, filtro de transporte, catálogo de providers e respostas HTTP `400`, encerrando o servidor ao final do teste.

## Addons de dados

Os providers disponíveis são descobertos em `/api/providers`. Esta base inclui:

- `sample`: sempre disponível, com dados demonstrativos.
- `csv`: ativo quando `ROAMGRAPH_DATA_DIR` contém `locations.csv` e `edges.csv`.
- `amadeus`: adapter preparado para voos; exige `AMADEUS_CLIENT_ID` e `AMADEUS_CLIENT_SECRET`. Opcionalmente, `AMADEUS_BASE_URL` permite apontar para outro ambiente da API e `AMADEUS_CACHE_MINUTES` define o TTL das ofertas em memória (padrão: 15 minutos). Quando ativo e selecionado em uma busca ponto-a-ponto, ofertas diretas são normalizadas e incluídas no resultado junto ao grafo multimodal existente.

Exemplo:

```powershell
$env:AMADEUS_CLIENT_ID="seu-client-id"
$env:AMADEUS_CLIENT_SECRET="seu-client-secret"
java -cp out com.roamgraph.api.RoamGraphServer 8080

Invoke-RestMethod "http://localhost:8080/api/providers/amadeus/search?origin=BER&destination=MAD&departureDate=2026-12-05"
```
- `flixbus`: reservado para integração comercial; exige `FLIXBUS_API_KEY`.
- `gtfs`: preparado para feeds locais; exige `GTFS_DATA_DIR` com `stops.txt`, `routes.txt`, `trips.txt` e `stop_times.txt`. Opcionalmente aceita `calendar.txt`, `calendar_dates.txt`, `fare_attributes.txt` e `fare_rules.txt`. Tarifas são convertidas de reais/dezenas monetárias para centavos; regras por rota e por origem/destino têm prioridade. Exemplo: `GET /api/providers/gtfs/connections?date=2026-12-05`. Quando configurado, os stops e conexões válidos também são mesclados ao grafo principal na data definida por `ROAMGRAPH_GTFS_DATE` (padrão `2026-12-05`).

Um addon só aparece como habilitado quando suas credenciais ou arquivos estão presentes. As integrações externas não são chamadas até o respectivo adapter ser implementado.

## Dados estruturados

Por padrão, o backend procura `data/locations.csv` e `data/edges.csv`. Outro diretório pode ser selecionado pela variável:

```powershell
$env:ROAMGRAPH_DATA_DIR="C:\caminho\para\os\csv"
java -cp out com.roamgraph.api.RoamGraphServer 8080
```

Os formatos e um conjunto mínimo de exemplos estão documentados em [data/README.md](data/README.md). O diretório [data/examples](data/examples) não substitui automaticamente o dataset demonstrativo.

## Como compilar e executar

### 1. Motor e API REST (Java 21 + Maven)

```powershell
# Compilar, executar testes com assertions e gerar o JAR
mvn test
mvn package

# Rodar demonstração do JAR
java -ea -cp target/roamgraph-1.0.0-SNAPSHOT.jar com.roamgraph.Main

# Subir API REST (http://localhost:8080)
java -cp target/roamgraph-1.0.0-SNAPSHOT.jar com.roamgraph.api.RoamGraphServer 8080
```

### Compilação manual alternativa (Java 21+)

```powershell
# Compilar código principal e testes
javac -d out src/main/java/com/roamgraph/model/*.java src/main/java/com/roamgraph/spatial/*.java src/main/java/com/roamgraph/graph/*.java src/main/java/com/roamgraph/engine/*.java src/main/java/com/roamgraph/data/*.java src/main/java/com/roamgraph/api/*.java src/main/java/com/roamgraph/*.java src/test/java/com/roamgraph/*.java

# Rodar suíte de testes (com assertions habilitadas)
java -ea -cp out com.roamgraph.RouterTests

# Rodar demonstração e benchmark dos cenários no terminal
java -cp out com.roamgraph.Main

# Subir API REST para o frontend (http://localhost:8080)
java -cp out com.roamgraph.api.RoamGraphServer 8080
```

### 2. Frontend com Mapa Interativo (Next.js + MapLibre GL)

```powershell
cd frontend
npm install
npm run dev
```

Acesse `http://localhost:3000` com a API Java rodando na porta `8080`.

### 3. Testes end-to-end do frontend

Com a API em `8080` e o frontend em `3000`, execute:

```powershell
cd frontend
npx playwright install chromium
npm run test:e2e
```

Os cenários cobrem carregamento de localidades/addons, filtro ônibus mais barato Wrocław→Praga, refresh manual de preços externos e resposta sem rota Berlim→Madrid.
