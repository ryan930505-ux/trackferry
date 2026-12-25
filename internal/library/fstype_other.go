//go:build !linux

package library

func isNetworkOrFusePath(string) bool {
	return false
}
