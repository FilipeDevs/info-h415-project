package ulb.dao;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.Persistence;

import ulb.exception.DaoException;
import ulb.object_db_model.Item;
import ulb.object_db_model.Player;

import java.io.File;
import java.util.List;

public class ObjectDbDao implements BenchmarkDao {
    private final String dbPath;
    private EntityManagerFactory emf;
    private EntityManager em;

    public ObjectDbDao(String dbPath) {
        this.dbPath = dbPath;
    }

    @Override
    public void init() {
        this.reopenDatabase();
    }

    private void reopenDatabase() {
        if (em != null && em.isOpen())
            em.close();
        if (emf != null && emf.isOpen())
            emf.close();
        this.emf = Persistence.createEntityManagerFactory(dbPath);
        this.em = emf.createEntityManager();
    }

    @Override
    public void clearDatabase() {
        if (em != null && em.isOpen())
            em.close();
        if (emf != null && emf.isOpen())
            emf.close();

        File dbFile = new File(dbPath);
        if (dbFile.exists()) {
            dbFile.delete();
        }

        this.emf = Persistence.createEntityManagerFactory(dbPath);
        this.em = emf.createEntityManager();
    }

    @Override
    public void insertPlayers(List<Player> players) throws DaoException {
        em.getTransaction().begin();
        int count = 0;

        try {
            for (Player player : players) {
                em.persist(player);

                // Regularly flush and clear to avoid keeping everything in the JVM memory.
                if (++count % 5000 == 0) {
                    em.flush();
                    em.clear();
                }
            }

            em.getTransaction().commit();
            em.clear();
        } catch (Exception e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.clear();
            throw new DaoException("Error inserting players into ObjectDB", e);
        }
    }

    @Override
    public int getPlayerWithRelations(String playername) {
        em.clear();

        Player player = em.find(Player.class, playername);
        if (player == null) {
            throw new IllegalArgumentException("Player not found: " + playername);
        }

        int relatedObjects = 0;
        if (player.getCurrentTeam() != null) {
            relatedObjects++;
        }
        if (player.getTeams() != null) {
            for (var team : player.getTeams()) {
                relatedObjects++;
                if (team.getMembers() != null) {
                    relatedObjects += team.getMembers().size();
                }
            }
        }
        if (player.getInventory() != null) {
            relatedObjects += player.getInventory().size();
            player.getInventory().keySet().forEach(Item::getName);
        }
        return relatedObjects;
    }

    @Override
    public void updateInventoryAmount(String playername, String itemName, int amount) {
        em.clear();
        em.getTransaction().begin();
        try {
            Player player = em.find(Player.class, playername);
            if (player == null || player.getInventory() == null) {
                throw new IllegalArgumentException("Player or inventory not found: " + playername);
            }

            var matchingItem = player.getInventory().keySet().stream()
                    .filter(item -> itemName.equals(item.getName()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Inventory item not found for player: " + playername + ", " + itemName));
            player.getInventory().put(matchingItem, amount);
            em.getTransaction().commit();
        } catch (Exception e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        }
    }

    @Override
    public List<String> searchLegendaryOwners(String requester) {
        em.clear();
        String jpql = """
                SELECT DISTINCT p.playername FROM Player p JOIN p.teams t JOIN t.members m
                WHERE m.legendary = true AND p.playername <> :requester
                """;
        return em.createQuery(jpql, String.class)
                .setParameter("requester", requester)
                .getResultList();
    }

    @Override
    public List<String> searchActiveLegendaryOfType(String requester, String type) {
        em.clear();
        String jpql = """
                SELECT DISTINCT p.playername FROM Player p JOIN p.currentTeam ct JOIN ct.members m
                WHERE m.legendary = true AND m.type1 = :type AND p.playername <> :requester
                """;
        return em.createQuery(jpql, String.class)
                .setParameter("type", type)
                .setParameter("requester", requester)
                .getResultList();
    }

    @Override
    public void deletePlayer(String playername) {
        em.clear();
        em.getTransaction().begin();
        try {
            Player player = em.find(Player.class, playername);
            if (player == null) {
                throw new IllegalArgumentException("Player not found: " + playername);
            }
            em.remove(player); // cascade to teams (CascadeType.ALL)
            em.getTransaction().commit();
        } catch (Exception e) {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            throw e;
        }
    }

    @Override
    public void close() {
        if (em != null && em.isOpen())
            em.close();
        if (emf != null && emf.isOpen())
            emf.close();
    }
}
