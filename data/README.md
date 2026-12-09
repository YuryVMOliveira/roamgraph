# Dados estruturados

O RoamGraph pode carregar localidades e itinerários agendados de CSV.

Por padrão, a aplicação procura `data/locations.csv` e `data/edges.csv`. Você também pode definir:

```powershell
$env:ROAMGRAPH_DATA_DIR="C:\caminho\para\dados"
java -cp out com.roamgraph.api.RoamGraphServer 8080
```

Os arquivos precisam estar no diretório configurado:

- `locations.csv`
- `edges.csv`

## locations.csv

```csv
code,name,countryCode,lat,lon,type
wroclaw,Wroclaw,PL,51.1079,17.0385,CITY
WRO,Wroclaw Airport,PL,51.1027,16.8858,AIRPORT
```

`type` aceita `CITY`, `AIRPORT` ou `GROUND_HUB`.

## edges.csv

```csv
from,to,departIsoUtc,arriveIsoUtc,costCents,mode,carrier
wroclaw,WRO,2026-12-05T05:30:00Z,2026-12-05T06:00:00Z,1000,LOCAL_TRANSFER,Shuttle
WRO,PRG,2026-12-05T08:00:00Z,2026-12-05T09:30:00Z,12000,FLIGHT,Airline
```

`mode` aceita `FLIGHT`, `BUS`, `TRAIN` ou `LOCAL_TRANSFER`. O custo usa centavos da moeda configurada internamente.

Se os arquivos não forem encontrados ou forem inválidos, a aplicação registra um aviso e usa o dataset demonstrativo de `SampleData`.
