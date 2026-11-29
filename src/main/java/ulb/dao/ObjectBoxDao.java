package ulb.dao;

import io.objectbox.Box;
import io.objectbox.BoxStore;
import io.objectbox.BoxStoreBuilder;
import io.objectbox.query.Query;
import io.objectbox.query.QueryBuilder;
import io.objectbox.query.QueryBuilder.StringOrder;
import ulb.exception.DaoException;
import ulb.object_box_model.InventoryEntry;
import ulb.object_box_model.Item;
import ulb.object_box_model.MyObjectBox;
import ulb.object_box_model.Player;
import ulb.object_box_model.Player_;
import ulb.object_box_model.Pokemon;
import ulb.object_box_model.Pokemon_;
import ulb.object_box_model.Team;
import ulb.object_box_model.Team_;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public class ObjectBoxDao implements BenchmarkDao {

    private final String dbDirectory;
    private BoxStore store;
    private Box<Player> playerBox;

    public ObjectBoxDao(String dbDirectory) {
        this.dbDirectory = dbDirectory;
    }

    @Override
    public void init() throws DaoException {
        File dir = new File(dbDirectory);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        try (var paths = Files.walk(dir.toPath())) {
            paths.filter(path -> !path.equals(dir.toPath()))
                    .sorted(Comparator.reverseOrder())
                    .forEach(this::deletePath);
        } catch (IOException e) {
            throw new DaoException("Error in init with ObjectBox", e);
        }

        BoxStoreBuilder builder = MyObjectBox.builder().directory(dir).maxSizeInKByte(30L * 1024 * 1024);

        this.store = builder.build();
        this.playerBox = store.boxFor(Player.class);
    }

    private void deletePath(Path path) {
        try {
            Files.delete(path);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to reset ObjectBox database: " + path, e);
        }
    }

    @Override
    public void clearDatabase() throws DaoException {
        if (store != null && !store.isClosed()) {
            store.close();
        }
        init();
    }

    @Override
    public void insertPlayers(List<ulb.object_db_model.Player> players) throws DaoException {
        final int batchSize = 5_000;

        store.runInTx(() -> {
            List<Player> batch = new ArrayList<>(batchSize);

            for (ulb.object_db_model.Player player : players) {
                Player obxPlayer = new Player(player.getPlayername(), player.getPasswordHash());

                if (player.getTeams() != null) {
                    for (ulb.object_db_model.Team team : player.getTeams()) {
                        Team obxTeam = new Team(team.getName());

                        if (team.getMembers() != null) {
                            for (ulb.object_db_model.Pokemon poke : team.getMembers()) {
                                Pokemon obxPoke = new Pokemon(
                                        poke.getName(),
                                        poke.getType1(),
                                        poke.getType2(),
                                        poke.getHp(),
                                        poke.getAttack(),
                                        poke.getDefense(),
                                        poke.getSpAtk(),
                                        poke.getSpDef(),
                                        poke.getSpeed(),
                                        poke.getGeneration(),
                                        poke.isLegendary());
                                obxTeam.getMembers().add(obxPoke);
                            }
                        }

                        obxPlayer.getTeams().add(obxTeam);

                        if (player.getCurrentTeam() != null &&
                                team.getName().equals(player.getCurrentTeam().getName())) {
                            obxPlayer.getCurrentTeam().setTarget(obxTeam);
                        }
                    }
                }

                if (player.getInventory() != null) {
                    for (Map.Entry<ulb.object_db_model.Item, Integer> entry : player.getInventory().entrySet()) {
                        ulb.object_db_model.Item item = entry.getKey();
                        Item obxItem = new Item(item.getName(), item.getDescription());
                        InventoryEntry invEntry = new InventoryEntry(obxItem, entry.getValue());
                        obxPlayer.getInventoryItemsCount().add(invEntry);
                    }
                }

                batch.add(obxPlayer);

                if (batch.size() == batchSize) {
                    playerBox.put(batch);
                    batch.clear();
                }
            }

            if (!batch.isEmpty()) {
                playerBox.put(batch);
            }
        });
    }

    @Override
    public int getPlayerWithRelations(String playername) {
        store.closeThreadResources();

        Query<Player> query = playerBox.query().equal(Player_.playername, playername, StringOrder.CASE_SENSITIVE)
                .build();
        try {
            Player player = query.findFirst();
            if (player == null) {
                throw new IllegalArgumentException("Player not found: " + playername);
            }

            int relatedObjects = 0;
            if (player.getCurrentTeam().getTarget() != null) {
                relatedObjects++;
            }
            for (Team team : player.getTeams()) {
                relatedObjects++;
                relatedObjects += team.getMembers().size();
            }
            for (InventoryEntry entry : player.getInventoryItemsCount()) {
                if (entry.getItem().getTarget() != null) {
                    entry.getItem().getTarget().getName();
                    relatedObjects++;
                }
            }
            return relatedObjects;
        } finally {
            query.close();
        }
    }

    @Override
    public void updateInventoryAmount(String playername, String itemName, int amount) {
        store.closeThreadResources();

        Query<Player> query = playerBox.query().equal(Player_.playername, playername, StringOrder.CASE_SENSITIVE)
                .build();
        try {
            Player player = query.findFirst();
            if (player == null) {
                throw new IllegalArgumentException("Player not found: " + playername);
            }
            InventoryEntry matchingEntry = player.getInventoryItemsCount().stream()
                    .filter(entry -> entry.getItem().getTarget() != null
                            && itemName.equals(entry.getItem().getTarget().getName()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Inventory item not found for player: " + playername + ", " + itemName));
            matchingEntry.setAmount(amount);
            store.runInTx(() -> store.boxFor(InventoryEntry.class).put(matchingEntry));
        } finally {
            query.close();
        }
    }

    @Override
    public List<String> searchLegendaryOwners(String requester) {
        store.closeThreadResources();

        QueryBuilder<Player> qb = otherPlayers(requester);
        qb.link(Player_.teams).link(Team_.members).equal(Pokemon_.legendary, true);
        return findNames(qb.build());
    }

    @Override
    public List<String> searchActiveLegendaryOfType(String requester, String type) {
        store.closeThreadResources();

        QueryBuilder<Player> qb = otherPlayers(requester);
        qb.link(Player_.currentTeam).link(Team_.members)
                .equal(Pokemon_.legendary, true)
                .equal(Pokemon_.type1, type, StringOrder.CASE_SENSITIVE);
        return findNames(qb.build());
    }

    private QueryBuilder<Player> otherPlayers(String requester) {
        return playerBox.query().notEqual(Player_.playername, requester, StringOrder.CASE_SENSITIVE);
    }

    @Override
    public void deletePlayer(String playername) {
        store.closeThreadResources();

        Query<Player> query = playerBox.query().equal(Player_.playername, playername, StringOrder.CASE_SENSITIVE)
                .build();
        try {
            Player player = query.findFirst();
            if (player == null) {
                throw new IllegalArgumentException("Player not found: " + playername);
            }
            store.runInTx(() -> {
                Box<Team> teamBox = store.boxFor(Team.class);
                Box<Pokemon> pokemonBox = store.boxFor(Pokemon.class);
                Box<InventoryEntry> invBox = store.boxFor(InventoryEntry.class);
                Box<Item> itemBox = store.boxFor(Item.class);

                for (Team team : player.getTeams()) {
                    pokemonBox.remove(new ArrayList<>(team.getMembers()));
                    teamBox.remove(team);
                }
                for (InventoryEntry entry : player.getInventoryItemsCount()) {
                    Item item = entry.getItem().getTarget();
                    if (item != null) {
                        itemBox.remove(item);
                    }
                    invBox.remove(entry);
                }
                playerBox.remove(player);
            });
        } finally {
            query.close();
        }
    }

    private List<String> findNames(Query<Player> query) {
        try {
            return Arrays.asList(query.property(Player_.playername).findStrings());
        } finally {
            query.close();
        }
    }

    @Override
    public void close() throws Exception {
        if (store != null && !store.isClosed()) {
            store.close();
        }
    }
}
