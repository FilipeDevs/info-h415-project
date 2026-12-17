# INFO-H415 : Advanced Databases

Object-Oriented Database: ObjectDB + ObjectBox

## Run the application

### 1. Start PostgreSQL with Docker

```sh
docker run -d --name postgres-pokemon -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres_password -e POSTGRES_DB=pokemon_db -p 5432:5432 postgres:latest
```

### 2. Inject the SQL schema into PostgreSQL

**Windows (PowerShell) :**

```powershell
Get-Content scripts/create_schema.sql | docker exec -i postgres-pokemon psql -U postgres -d pokemon_db
```

**Linux / macOS (Bash / Zsh) :**

```sh
docker exec -i postgres-pokemon psql -U postgres -d pokemon_db < scripts/create_schema.sql
```

### 3. Run the application

```sh
mvn clean compile exec:java
```

## Links

- [pokemons.csv](https://www.kaggle.com/datasets/mlomuscio/pokemon)
- [items.csv](https://www.kaggle.com/datasets/mylesoneill/pokemon-sun-and-moon-gen-7-stats)
