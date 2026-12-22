package ru.kubsu.subscriptionmanager;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.RoomDatabase;
import androidx.room.Update;
import java.util.List;

@Database(entities = {AppDatabase.Subscription.class, AppDatabase.Category.class,
        AppDatabase.Rate.class, AppDatabase.Template.class}, version = 1)
public abstract class AppDatabase extends RoomDatabase {
    public abstract Records records();

    @Entity(tableName = "Categories", indices = @Index(value = "name", unique = true))
    public static class Category {
        @PrimaryKey(autoGenerate = true) public long id;
        @NonNull public String name = "";
        public boolean builtIn;
    }

    @Entity(tableName = "Subscriptions", indices = @Index("categoryId"), foreignKeys =
            @ForeignKey(entity = Category.class, parentColumns = "id",
                    childColumns = "categoryId", onDelete = ForeignKey.RESTRICT))
    public static class Subscription {
        @PrimaryKey(autoGenerate = true) public long id;
        @NonNull public String name = "";
        public long minorUnits;
        @NonNull public String currency = "RUB";
        @NonNull public String billingDate = "";
        @NonNull public String period = "MONTH";
        public long categoryId;
        @NonNull public String cancelInfo = "";
        public int anchorDay;
        @NonNull public String lastNotified = "";
    }

    @Entity(tableName = "ExchangeRates")
    public static class Rate {
        @PrimaryKey @NonNull public String currency = "";
        @NonNull public String rubles = "";
        @NonNull public String effectiveDate = "";
        public long fetchedAt;
    }

    @Entity(tableName = "Templates")
    public static class Template {
        @PrimaryKey public long id;
        @NonNull public String name = "";
        public long minorUnits;
        @NonNull public String currency = "RUB";
        @NonNull public String period = "MONTH";
        @NonNull public String cancelInfo = "";
    }

    @Dao
    public interface Records {
        @Query("SELECT * FROM Subscriptions ORDER BY billingDate, name COLLATE NOCASE, id")
        List<Subscription> subscriptions();

        @Query("SELECT * FROM Subscriptions WHERE id = :id")
        Subscription subscription(long id);

        @Insert long insert(Subscription entry);
        @Update int update(Subscription entry);
        @Query("DELETE FROM Subscriptions WHERE id = :id") void deleteSubscription(long id);
        @Query("DELETE FROM Subscriptions") void deleteSubscriptions();
        @Query("SELECT COUNT(*) FROM Subscriptions WHERE categoryId = :id") int categoryUses(long id);

        @Query("SELECT * FROM Categories ORDER BY builtIn DESC, id") List<Category> categories();
        @Insert long insert(Category entry);
        @Update int update(Category entry);
        @Query("DELETE FROM Categories WHERE id = :id AND builtIn = 0") void deleteCategory(long id);
        @Query("DELETE FROM Categories") void deleteCategories();

        @Query("SELECT * FROM ExchangeRates") List<Rate> rates();
        @Insert(onConflict = OnConflictStrategy.REPLACE) void putRates(List<Rate> rates);
        @Query("DELETE FROM ExchangeRates") void deleteRates();

        @Query("SELECT * FROM Templates ORDER BY id") List<Template> templates();
        @Insert(onConflict = OnConflictStrategy.IGNORE) void insertTemplates(List<Template> templates);
    }
}
