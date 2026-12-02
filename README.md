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

## Como compilar e executar

### 1. Motor e API REST (Java 21+)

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
