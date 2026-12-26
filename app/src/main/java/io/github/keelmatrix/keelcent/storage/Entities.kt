package io.github.keelmatrix.keelcent.storage

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** UTC epoch milliseconds. Revision is local optimistic concurrency metadata. */
data class Audit(
    val createdAt: Long, val createdBy: String, val updatedAt: Long, val updatedBy: String,
    val revision: Long, val deletedAt: Long? = null
)

@Entity(tableName = "identities", indices = [Index("authUid", unique = true)])
data class IdentityRow(
    @PrimaryKey val id: String, val authUid: String?, @Embedded val audit: Audit
)

// This device's acting identity is separate from ownership of any particular profile.
@Entity(tableName = "local_actor", foreignKeys = [
    ForeignKey(IdentityRow::class, ["id"], ["identityId"])
], indices = [Index("identityId")])
data class ActorRow(@PrimaryKey val slot: Int = 1, val identityId: String)

@Entity(tableName = "profiles", foreignKeys = [
    ForeignKey(IdentityRow::class, ["id"], ["ownerId"])
], indices = [Index("ownerId")])
data class ProfileRow(
    @PrimaryKey val id: String, val name: String, val currency: String, val ownerId: String,
    @Embedded val audit: Audit,
    @ColumnInfo(defaultValue = "2") val scale: Int
)

@Entity(tableName = "accounts", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"])
], indices = [
    Index("profileId", "id", unique = true)
])
data class AccountRow(
    @PrimaryKey val id: String, val profileId: String,
    val name: String, val opening: Long, val currency: String, val archivedAt: Long?,
    @Embedded val audit: Audit,
    @ColumnInfo(defaultValue = "2") val scale: Int
)

@Entity(tableName = "members", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(IdentityRow::class, ["id"], ["identityId"])
], indices = [
    Index("profileId", "id", unique = true),
    Index("identityId"),
    Index("profileId", "identityId", unique = true)
])
data class MemberRow(
    @PrimaryKey val id: String, val profileId: String,
    val name: String, val nameRu: String, val identityId: String?, val archivedAt: Long?,
    @Embedded val audit: Audit
)

@Entity(tableName = "categories", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "parentId"])
], indices = [
    Index("profileId", "id", unique = true),
    Index("profileId", "parentId")
])
data class CategoryRow(
    @PrimaryKey val id: String, val profileId: String,
    val name: String, val nameRu: String, val kind: String, val parentId: String?,
    val icon: String, val tint: String, val archivedAt: Long?,
    @Embedded val audit: Audit
)

@Entity(tableName = "entries", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(AccountRow::class, ["profileId", "id"], ["profileId", "accountId"]),
    ForeignKey(AccountRow::class, ["profileId", "id"], ["profileId", "toAccountId"]),
    ForeignKey(MemberRow::class, ["profileId", "id"], ["profileId", "payerId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "categoryId"])
], indices = [
    Index("profileId", "id", unique = true),
    Index("profileId", "accountId"),
    Index("profileId", "toAccountId"),
    Index("profileId", "payerId"),
    Index("profileId", "categoryId"),
    Index("profileId", "localDay", "nanoOfDay", "id", name = "entries_chronology")
])
data class EntryRow(
    @PrimaryKey val id: String, val profileId: String,
    val kind: String, val amount: Long, val currency: String, val categoryId: String?,
    val accountId: String, val toAccountId: String?, val payerId: String,
    val localDay: Long, val nanoOfDay: Long, val zone: String, val note: String,
    @Embedded val audit: Audit,
    @ColumnInfo(defaultValue = "2") val scale: Int,
    @ColumnInfo(defaultValue = "''") val quotes: String,
    val scheduleId: String? = null,
    val scheduledDay: Long? = null
)

@Entity(tableName = "budgets", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "categoryId"])
], indices = [
    Index("profileId", "id", unique = true),
    Index("profileId", "categoryId", unique = true)
])
data class BudgetRow(
    @PrimaryKey val id: String, val profileId: String,
    val categoryId: String, val amount: Long, val currency: String,
    @Embedded val audit: Audit,
    @ColumnInfo(defaultValue = "2") val scale: Int
)

@Entity(tableName = "favorites", foreignKeys = [
    ForeignKey(ProfileRow::class, ["id"], ["profileId"]),
    ForeignKey(CategoryRow::class, ["profileId", "id"], ["profileId", "categoryId"])
], indices = [
    Index("profileId", "id", unique = true),
    Index("profileId", "categoryId", unique = true)
])
data class FavoriteRow(
    @PrimaryKey val id: String, val profileId: String,
    val categoryId: String, val position: Int,
    @Embedded val audit: Audit
)
