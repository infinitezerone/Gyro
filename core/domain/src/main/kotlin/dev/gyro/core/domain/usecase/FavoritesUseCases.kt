package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/** 观察收藏夹某层子节点（文件夹在前）。[parentId] 为 null 即根目录。 */
class ObserveFavoriteChildrenUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    operator fun invoke(parentId: String?): Flow<List<FavoriteNode>> =
        repository.observeChildren(parentId)
}

/** 观察单个收藏节点。 */
class ObserveFavoriteNodeUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    operator fun invoke(id: String): Flow<FavoriteNode?> = repository.observeNode(id)
}

/** 观察收藏夹全树概览（首页入口卡的「N 个文件夹 · M 项」）。 */
class ObserveFavoritesOverviewUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    operator fun invoke(): Flow<FavoritesOverview> = repository.observeOverview()
}

/** 观察全树节点；「移动到」目标选择用。 */
class ObserveFavoritesAllUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    operator fun invoke(): Flow<List<FavoriteNode>> = repository.observeAll()
}

/** 在收藏夹（根或某子夹）下新建文件夹。 */
class CreateFavoriteFolderUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    suspend operator fun invoke(parentId: String?, title: String): FavoriteNode =
        repository.createFolder(parentId, title)
}

/** 收藏一条内容快捷方式，默认进收藏夹根目录。 */
class AddFavoriteUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    suspend operator fun invoke(targetUri: String, title: String, parentId: String? = null): FavoriteNode =
        repository.addItem(parentId, targetUri, title)
}

/** 重命名收藏节点（文件夹或快捷方式）。 */
class RenameFavoriteUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    suspend operator fun invoke(id: String, title: String) = repository.rename(id, title)
}

/** 移动收藏节点到另一层；目标为自身子树时被仓库层拒绝（no-op）。 */
class MoveFavoriteUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    suspend operator fun invoke(id: String, newParentId: String?) = repository.move(id, newParentId)
}

/** 删除收藏节点；只删快捷方式/文件夹本身，不动源内容。 */
class DeleteFavoriteUseCase @Inject constructor(
    private val repository: FavoritesRepository,
) {
    suspend operator fun invoke(id: String) = repository.delete(id)
}
