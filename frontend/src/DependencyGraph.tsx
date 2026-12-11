import { useMemo, useState } from "react";
import {
  Background,
  Controls,
  MiniMap,
  MarkerType,
  ReactFlow,
  type Edge,
  type Node,
} from "@xyflow/react";
import "@xyflow/react/dist/style.css";

type GraphDependency = {
  source: string;
  kind: "internal" | "external";
  target?: string;
};

type GraphImpact = {
  path: string;
  depth: number;
};

type GraphNodeData = {
  label: string;
};

type DependencyGraphProps = {
  files: string[];
  dependencies: GraphDependency[];
  changedFile: string;
  impactedFiles: GraphImpact[];
};

function getNodeLabel(path: string): string {
  const parts = path.split("/");
  const fileName = parts.pop() ?? path;
  const parent = parts.pop();

  return parent ? `${fileName} · ${parent}` : fileName;
}

export default function DependencyGraph({
  files,
  dependencies,
  changedFile,
  impactedFiles,
}: DependencyGraphProps) {
  const [focusedPath, setFocusedPath] = useState(changedFile);

  const { nodes, edges } = useMemo(() => {
    const graphFiles = new Set(files);

    for (const dependency of dependencies) {
      if (dependency.kind === "internal" && dependency.target) {
        graphFiles.add(dependency.source);
        graphFiles.add(dependency.target);
      }
    }

    const graphFileSet = graphFiles;
    const impactDepth = new Map(
      impactedFiles.map((file) => [file.path, file.depth]),
    );
    const positionedFiles = [...graphFiles].sort((a, b) => a.localeCompare(b));

    // Position files with internal relationships in dependency layers.
    const internalDependencies = dependencies.filter(
      (dependency) =>
        dependency.kind === "internal" &&
        dependency.target &&
        graphFileSet.has(dependency.source) &&
        graphFileSet.has(dependency.target),
    );

    const connectedFiles = new Set<string>();
    const incomingCount = new Map<string, number>();
    const outgoing = new Map<string, string[]>();

    for (const dependency of internalDependencies) {
      connectedFiles.add(dependency.source);
      connectedFiles.add(dependency.target!);

      incomingCount.set(
        dependency.target!,
        (incomingCount.get(dependency.target!) ?? 0) + 1,
      );

      const targets = outgoing.get(dependency.source) ?? [];
      targets.push(dependency.target!);
      outgoing.set(dependency.source, targets);
    }

    const layers = new Map<string, number>();
    const queue = positionedFiles.filter(
      (file) =>
        connectedFiles.has(file) && !incomingCount.has(file),
    );

    for (const file of queue) {
      layers.set(file, 0);
    }

    for (let index = 0; index < queue.length; index += 1) {
      const source = queue[index];
      const sourceLayer = layers.get(source) ?? 0;

      for (const target of outgoing.get(source) ?? []) {
        const nextLayer = sourceLayer + 1;
        layers.set(
          target,
          Math.max(layers.get(target) ?? 0, nextLayer),
        );

        const remaining = (incomingCount.get(target) ?? 1) - 1;
        incomingCount.set(target, remaining);

        if (remaining === 0) {
          queue.push(target);
        }
      }
    }

    // Keep any cyclic or otherwise unlayered connected nodes visible.
    for (const file of connectedFiles) {
      if (!layers.has(file)) {
        layers.set(file, 0);
      }
    }

    const layerRows = new Map<number, number>();
    const unrelatedFiles = positionedFiles.filter(
      (file) => !connectedFiles.has(file),
    );

    const nextNodes: Node<GraphNodeData>[] = positionedFiles.map(
      (path) => {
        let x: number;
        let y: number;

        if (connectedFiles.has(path)) {
          const layer = layers.get(path) ?? 0;
          const row = layerRows.get(layer) ?? 0;

          layerRows.set(layer, row + 1);
          x = 100 + layer * 320;
          y = 70 + row * 135;
        } else {
          const unrelatedIndex = unrelatedFiles.indexOf(path);
          const row = Math.floor(unrelatedIndex / 4);
          const column = unrelatedIndex % 4;

          x = 1100 + column * 280;
          y = 70 + row * 135;
        }

        const isChanged = path === changedFile;
        const depth = impactDepth.get(path);
        const isImpacted = depth !== undefined;

        return {
          id: path,
          type: "default",
          position: { x, y },
          data: { label: getNodeLabel(path) },
          selected: path === focusedPath,
          style: {
            width: 240,
            padding: "13px",
            borderRadius: 9,
            border: isChanged
              ? "1px solid #a78bfa"
              : isImpacted
                ? "1px solid #e5a45e"
                : "1px solid #34394b",
            background: isChanged
              ? "rgba(139, 92, 246, 0.2)"
              : isImpacted
                ? "rgba(229, 164, 94, 0.12)"
                : "#171b27",
            color: "#eef0f8",
            fontSize: 11,
            fontFamily: "SFMono-Regular, Consolas, monospace",
            boxShadow: isChanged
              ? "0 0 20px rgba(167, 139, 250, 0.16)"
              : "none",
          },
        };
      },
    );

    const seenEdges = new Set<string>();
    const nextEdges: Edge[] = [];

    for (const dependency of dependencies) {
      if (
        dependency.kind !== "internal" ||
        !dependency.target ||
        !graphFileSet.has(dependency.source) ||
        !graphFileSet.has(dependency.target)
      ) {
        continue;
      }

      const edgeKey = `${dependency.source}->${dependency.target}`;

      if (seenEdges.has(edgeKey)) {
        continue;
      }

      seenEdges.add(edgeKey);

      const isImpactEdge =
        impactDepth.has(dependency.source) &&
        (impactDepth.has(dependency.target) ||
          dependency.target === changedFile);

      nextEdges.push({
        id: edgeKey,
        source: dependency.source,
        target: dependency.target,
        type: "smoothstep",
        animated: isImpactEdge,
        markerEnd: { type: MarkerType.ArrowClosed },
        style: {
          stroke: isImpactEdge ? "#e5a45e" : "#626b82",
          strokeWidth: isImpactEdge ? 2 : 1.3,
        },
      });
    }

    return { nodes: nextNodes, edges: nextEdges };
  }, [files, dependencies, changedFile, impactedFiles, focusedPath]);

  const focusedNode = nodes.some((node) => node.id === focusedPath)
      ? focusedPath
      : changedFile;
  const focusedDepth = impactedFiles.find(
    (file) => file.path === focusedNode,
  )?.depth;

  return (
    <div className="dependency-graph-section">
      <div className="dependency-graph-heading">
        <div>
          <h4>Interactive dependency graph</h4>
          <p>
            Explore analyzed files and their resolved internal import
            relationships.
          </p>
        </div>
        <span>{nodes.length} files · {edges.length} connections</span>
      </div>

      <div className="dependency-graph-legend">
        <span><i className="graph-legend-changed" /> Changed file</span>
        <span><i className="graph-legend-impacted" /> Impacted dependent</span>
        <span><i className="graph-legend-normal" /> Other dependency file</span>
      </div>

      {nodes.length === 0 ? (
        <p>No analyzed files are available to visualize.</p>
      ) : (
        <div className="dependency-graph-canvas">
          <ReactFlow
            nodes={nodes}
            edges={edges}
            onNodeClick={(_, node) => setFocusedPath(node.id)}
            fitView
            fitViewOptions={{ padding: 0.2 }}
            minZoom={0.15}
            maxZoom={2}
            nodesConnectable={false}
            nodesDraggable
            elementsSelectable
          >
            <Background color="#34394b" gap={22} size={1} />
            <Controls showInteractive={false} />
            <MiniMap
              pannable
              zoomable
              nodeColor={(node) => {
                if (node.id === changedFile) return "#a78bfa";
                if (impactDepthFor(node.id, impactedFiles)) return "#e5a45e";
                return "#596176";
              }}
            />
          </ReactFlow>
        </div>
      )}

      <div className="dependency-graph-selection">
        <span>SELECTED FILE</span>
        <code>{focusedNode}</code>
        <small>
          {focusedNode === changedFile
            ? "Changed file"
            : focusedDepth === 1
              ? "Direct dependent"
              : focusedDepth !== undefined
                ? `Transitive dependent · depth ${focusedDepth}`
                : "Analyzed file · no identified impact path"}
        </small>
      </div>
    </div>
  );
}

function impactDepthFor(
  path: string,
  impactedFiles: GraphImpact[],
): boolean {
  return impactedFiles.some((file) => file.path === path);
}
