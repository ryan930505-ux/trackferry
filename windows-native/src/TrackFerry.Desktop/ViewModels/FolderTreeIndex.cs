using TrackFerry.CoreBridge.Models;

namespace TrackFerry.Desktop.ViewModels;

// 换目录、展开和搜索共用同一棵树的父子关系，子节点沿用接口顺序。
internal sealed class FolderTreeIndex(FolderTreePayload tree)
{
    internal FolderTreePayload Tree { get; } = tree;
    private readonly Dictionary<string, FolderNodeItem> _nodes = tree.Nodes.ToDictionary(n => n.Id, StringComparer.Ordinal);
    private readonly ILookup<string, FolderNodeItem> _children = tree.Nodes
        .Where(n => !string.IsNullOrWhiteSpace(n.ParentId))
        .ToLookup(n => n.ParentId, StringComparer.Ordinal);

    internal void AddPath(string id, HashSet<string> path, bool includeSelf = true)
    {
        if (!includeSelf && _nodes.TryGetValue(id, out var node)) id = node.ParentId;
        while (!string.IsNullOrEmpty(id) && _nodes.TryGetValue(id, out var n))
        {
            if (!path.Add(id) && includeSelf) break;
            id = n.ParentId;
        }
    }

    internal readonly record struct Row(FolderNodeItem Node, int Depth, bool HasKids, bool IsOpen);

    internal List<Row> Rows(string term, HashSet<string> expanded, out int hits)
    {
        hits = 0;
        HashSet<string>? allowed = null;
        if (term.Length > 0)
        {
            allowed = new(StringComparer.Ordinal);
            foreach (var node in Tree.Nodes)
            {
                if (!node.Name.Contains(term, StringComparison.OrdinalIgnoreCase)) continue;
                hits++;
                AddPath(node.Id, allowed);
            }
        }

        var rows = new List<Row>();
        void Collect(FolderNodeItem node, int depth)
        {
            if (allowed != null && !allowed.Contains(node.Id)) return;
            var open = allowed != null || expanded.Contains(node.Id);
            var index = rows.Count;
            rows.Add(new Row(node, depth, _children.Contains(node.Id), open));
            if (!open || !_children.Contains(node.Id)) return;
            foreach (var child in _children[node.Id]) Collect(child, depth + 1);
            if (allowed != null && rows.Count == index + 1) rows[index] = new Row(node, depth, false, open);
        }
        if (!string.IsNullOrWhiteSpace(Tree.RootId) && _nodes.TryGetValue(Tree.RootId, out var root)) Collect(root, 0);
        return rows;
    }
}
