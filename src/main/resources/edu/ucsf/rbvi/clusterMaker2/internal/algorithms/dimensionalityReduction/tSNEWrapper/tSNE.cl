// Compute the sums needed for the gradient of t-SNE for one point.
// See com.jujutsu.tsne.Gradient
__kernel void Gradient(const int n, __global const float* P, __global const float2* Y, __global float* result)
{
	const int i = get_global_id(0);
	const float2 y = Y[i];
	__global const float* row = P + (size_t)i * n;

	float2 attraction = (float2)(0.0f, 0.0f);
	float2 repulsion = (float2)(0.0f, 0.0f);
	float total = 0.0f;
	for (int j = 0; j < n; j++) {
		const float2 diff = y - Y[j];
		const float num = j == i ? 0.0f : 1.0f / (1.0f + diff.x*diff.x + diff.y*diff.y);
		total += num;
		attraction += row[j] * num * diff;
		repulsion += num * num * diff;
	}
	result[5*i] = attraction.x;
	result[5*i + 1] = attraction.y;
	result[5*i + 2] = repulsion.x;
	result[5*i + 3] = repulsion.y;
	result[5*i + 4] = total;
}
